"""Verify one archived scan at a time. Run on the Docker host, dry by default."""
import argparse
import json
import subprocess
import sys

NEXTCLOUD = r"""
chdir('/var/www/html');
require 'lib/base.php';
\OCP\Server::get(\OCP\App\IAppManager::class)->loadApp('scanpost');
$job = \OCP\Server::get(\OCA\Scanpost\BackgroundJob\Archive::class);
$request = json_decode(stream_get_contents(STDIN), true, flags: JSON_THROW_ON_ERROR);
$result = match ($request['action']) {
    'pending' => $job->pendingCleanup(),
    'check' => $job->checkCleanup($request['doc']),
    'finish' => $job->finishCleanup($request['receipt']),
};
echo json_encode($result, JSON_THROW_ON_ERROR);
"""

# Run inside Paperless, with no network-facing delete credential. The archive
# worker sends only the verified receipt fields, never a query or a file path.
PAPERLESS = '''
import hashlib
import json
import sys
from uuid import UUID
from django.conf import settings
from django.db import transaction
from django.utils.dateparse import parse_datetime
from documents.models import Document
from documents.tasks import empty_trash

request = json.load(sys.stdin)
r = request["receipt"]
pk = r["doc"]
with transaction.atomic():
    doc = Document.objects.select_for_update().get(pk=pk)
    if (settings.EMPTY_TRASH_DIR or doc.owner_id != r["owner"]
            or doc.owner.username != "scanpost-mobile"
            or not doc.tags.filter(pk=r["marker"], owner_id=doc.owner_id, name="Scanpost Inbox").exists()
            or doc.original_filename != "scanpost-" + str(UUID(r["scan"])) + ".pdf"
            or doc.modified != parse_datetime(r["revision"])
            or doc.mime_type != "application/pdf" or doc.root_document_id is not None
            or Document.global_objects.filter(root_document_id=pk).exists()):
        raise RuntimeError("Source no longer eligible")
    with doc.archive_file as pdf:
        if hashlib.file_digest(pdf, "sha256").hexdigest() != r["digest"]:
            raise RuntimeError("Archive changed")
    if request["apply"] is True:
        doc.delete()
        if not Document.deleted_objects.filter(pk=pk).exists():
            raise RuntimeError("Missing trash entry")
        empty_trash(doc_ids=[pk])
        if Document.global_objects.filter(pk=pk).exists():
            raise RuntimeError("Cleanup incomplete")
print(json.dumps({"verified": pk}))
'''


def invoke(command, **data):
    result = subprocess.run(["docker", "exec", "-i", *command], input=json.dumps(data),
                            text=True, capture_output=True, check=True)
    return json.loads(result.stdout)


def cloud(action, **data):
    return invoke(["-u", "www-data", "nextcloud-app", "php", "-r", NEXTCLOUD], action=action, **data)


def cleanup(apply):
    if type(apply) is not bool:
        raise ValueError("Explicit cleanup mode required")
    failures = 0
    for row in cloud("pending"):
        pk = int(row["doc"])
        try:
            receipt = cloud("check", doc=pk)
            if receipt["doc"] != pk or pk <= 0:
                raise ValueError("Mismatched receipt")
            result = invoke(["paperless", "python", "manage.py", "shell", "-v", "0", "-c", PAPERLESS],
                            receipt=receipt, apply=apply)
            if result != {"verified": pk}:
                raise ValueError("Missing confirmation")
            if apply:
                cloud("finish", receipt=receipt)
            print("Removed" if apply else "Verified", pk)
        except (ValueError, KeyError, subprocess.CalledProcessError):
            failures += 1
            print(f"Check document {pk} and its archive before retrying.", file=sys.stderr)
    return int(failures > 0)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="Permanently remove verified Paperless originals")
    sys.exit(cleanup(parser.parse_args().apply))
