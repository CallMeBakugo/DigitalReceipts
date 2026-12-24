"""Run on the Docker host after installing the Nextcloud app. No credentials are printed."""
import json
import subprocess
import sys
from urllib.parse import urlsplit


def run(args, data=None):
    return subprocess.run(args, input=data, text=True, capture_output=True, check=True).stdout.strip()


PROVISION = '''
import json
from django.contrib.auth import get_user_model
from django.contrib.auth.models import Permission
from django.db import transaction
from django.conf import settings
from rest_framework.authtoken.models import Token
from documents.models import Tag
if settings.EMPTY_TRASH_DIR:
    raise RuntimeError("Empty-trash retention is configured. Review it before enabling DigitalReceipts.")
with transaction.atomic():
    user, created = get_user_model().objects.get_or_create(username="scanpost-mobile")
    if not created and (user.has_usable_password() or user.is_staff or user.is_superuser or not user.is_active):
        raise RuntimeError("Existing account is not the DigitalReceipts service account.")
    if user.groups.exists():
        raise RuntimeError("Remove inherited permissions from the service account before pairing.")
    user.set_unusable_password()
    user.save()
    permissions = {"add_document","view_document","view_tag","add_tag","view_paperlesstask","view_uisettings"}
    allowed = Permission.objects.filter(content_type__app_label="documents", codename__in=permissions)
    if set(allowed.values_list("codename", flat=True)) != permissions:
        raise RuntimeError("Required Paperless permissions are missing.")
    # Replace legacy grants, including delete_document, and invalidate the old pairing.
    user.user_permissions.set(allowed)
    marker,_=Tag.objects.get_or_create(owner=user,name="Scanpost Inbox", defaults={"is_inbox_tag":False})
    Token.objects.filter(user=user).delete()
    token=Token.objects.create(user=user)
    print(json.dumps({"owner":str(user.pk),"marker":str(marker.pk),"token":token.key}))
'''


def provision(cloud_user, paperless_url):
    url = urlsplit(paperless_url)
    if (not paperless_url.startswith("https://") or not url.hostname or url.username is not None
            or any(c in paperless_url for c in "?#\\") or any(ord(c) <= 32 or ord(c) == 127 for c in paperless_url)
            or url.port == 0):
        raise ValueError("Use the Paperless HTTPS base address without credentials, query, or fragment.")
    run(["docker","exec","-u","www-data","nextcloud-app","php","occ","user:info",cloud_user])
    config = run(["docker","exec","-i","paperless","python","manage.py","shell","-v","0","-c",PROVISION])
    values = dict(cleanup="disabled", destination=cloud_user, paperless=paperless_url.rstrip("/"), **json.loads(config))
    code = r"""chdir('/var/www/html');require 'lib/base.php';
    $values=json_decode(stream_get_contents(STDIN), true, flags: JSON_THROW_ON_ERROR);
    $config=\OCP\Server::get(\OCP\IAppConfig::class);
    foreach($values as $key=>$value){$config->setValueString('scanpost',$key,$value,false,$key==='token');}"""
    run(["docker","exec","-i","-u","www-data","nextcloud-app","php","-r",code], json.dumps(values))
    print("DigitalReceipts configured. Pair again with the new token. Source cleanup is disabled.")


if __name__ == "__main__":
    provision(*sys.argv[1:])
