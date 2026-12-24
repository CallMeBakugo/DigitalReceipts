"""Exercise the embedded Paperless commands without Docker, network, or real data."""
import hashlib
import io
import json
import sys
import unittest
from contextlib import nullcontext, redirect_stdout
from datetime import datetime
from types import SimpleNamespace as NS
from unittest.mock import Mock, patch
from uuid import uuid4

import cleanup
import provision


class ProvisionTest(unittest.TestCase):
    def test_invalid_addresses_do_not_touch_containers(self):
        with patch.object(provision, "run") as run:
            for url in ("http://example.org", "https://user@example.org", "https://example.org/?q=x",
                        "https://example.org/#fragment", "https://example.org\\path", "https://example.org:65536"):
                with self.assertRaises(ValueError):
                    provision.provision("example", url)
            run.assert_not_called()

    def test_upgrade_replaces_grants_and_rotates_token(self):
        user = Mock(pk=5, is_staff=False, is_superuser=False, is_active=True)
        user.has_usable_password.return_value = False
        user.groups.exists.return_value = False
        users, permissions, tags, tokens = Mock(), Mock(), Mock(), Mock()
        users.objects.get_or_create.return_value = (user, False)
        tags.objects.get_or_create.return_value = (NS(pk=11), False)
        allowed = permissions.objects.filter.return_value
        required = {"view_document", "add_document", "add_tag", "view_tag", "view_paperlesstask", "view_uisettings"}
        allowed.values_list.return_value = required
        tokens.objects.create.return_value = NS(key="synthetic")
        modules = {
            "django.contrib.auth": NS(get_user_model=lambda: users),
            "django.contrib.auth.models": NS(Permission=permissions),
            "django.db": NS(transaction=NS(atomic=nullcontext)),
            "django.conf": NS(settings=NS(EMPTY_TRASH_DIR=None)),
            "rest_framework.authtoken.models": NS(Token=tokens),
            "documents.models": NS(Tag=tags),
        }
        with patch.dict(sys.modules, modules), redirect_stdout(io.StringIO()) as output:
            exec(provision.PROVISION, {})
            self.assertEqual(json.loads(output.getvalue())["token"], "synthetic")
            permissions.objects.filter.assert_called_once_with(content_type__app_label="documents", codename__in=required)
            user.user_permissions.set.assert_called_once_with(allowed)
            tokens.objects.filter.return_value.delete.assert_called_once_with()
            tokens.objects.create.assert_called_once_with(user=user)
            user.groups.exists.return_value = True
            with self.assertRaises(RuntimeError):
                exec(provision.PROVISION, {})
            tokens.objects.create.assert_called_once()


class CleanupTest(unittest.TestCase):
    def setUp(self):
        scan = str(uuid4())
        self.receipt = dict(doc=23, owner=5, marker=11, scan=scan, revision="2026-01-01T00:00:00Z",
                            digest=hashlib.sha256(b"synthetic").hexdigest())
        self.doc = Mock(owner_id=5, owner=NS(username="scanpost-mobile"), mime_type="application/pdf",
                        original_filename=f"scanpost-{scan}.pdf", root_document_id=None,
                        modified=datetime.fromisoformat(self.receipt["revision"]), archive_file=io.BytesIO(b"synthetic"))
        self.model, self.purge = Mock(), Mock()
        self.model.objects.select_for_update.return_value.get.return_value = self.doc
        self.model.global_objects.filter.return_value.exists.return_value = False
        self.model.deleted_objects.filter.return_value.exists.return_value = True

    def execute(self, apply=True):
        modules = {
            "django.db": NS(transaction=NS(atomic=nullcontext)),
            "django.conf": NS(settings=NS(EMPTY_TRASH_DIR=None)),
            "django.utils.dateparse": NS(parse_datetime=datetime.fromisoformat),
            "documents.models": NS(Document=self.model),
            "documents.tasks": NS(empty_trash=self.purge),
        }
        data = json.dumps(dict(receipt=self.receipt, apply=apply))
        with patch.dict(sys.modules, modules), patch("sys.stdin", io.StringIO(data)), redirect_stdout(io.StringIO()):
            exec(cleanup.PAPERLESS, {})

    def test_dry_run(self):
        self.execute(False)
        self.doc.delete.assert_not_called()
        self.purge.assert_not_called()

    def test_exact_document_only(self):
        self.execute()
        self.model.objects.select_for_update.return_value.get.assert_called_once_with(pk=23)
        self.doc.tags.filter.assert_called_once_with(pk=11, owner_id=5, name="Scanpost Inbox")
        self.doc.delete.assert_called_once_with()
        self.purge.assert_called_once_with(doc_ids=[23])

    def test_changed_receipts_hold(self):
        for key, value in (("owner", 6), ("scan", str(uuid4())), ("revision", "2026-01-02T00:00:00Z"), ("digest", "")):
            with self.subTest(key=key), patch.dict(self.receipt, {key: value}), self.assertRaises(RuntimeError):
                self.execute()
        self.doc.delete.assert_not_called()
        self.purge.assert_not_called()

    def test_versions_and_missing_marker_hold(self):
        self.model.global_objects.filter.return_value.exists.return_value = True
        with self.assertRaises(RuntimeError):
            self.execute()
        self.model.global_objects.filter.return_value.exists.return_value = False
        self.doc.tags.filter.return_value.exists.return_value = False
        with self.assertRaises(RuntimeError):
            self.execute()
        self.doc.delete.assert_not_called()
        self.purge.assert_not_called()

    def test_no_trash_confirmation_no_purge(self):
        self.model.deleted_objects.filter.return_value.exists.return_value = False
        with self.assertRaises(RuntimeError):
            self.execute()
        self.purge.assert_not_called()

    def test_no_cloud_receipt_no_paperless_command(self):
        with patch.object(cleanup, "cloud", side_effect=[[{"doc": 23}], ValueError()]), \
                patch.object(cleanup, "invoke") as invoke, patch("sys.stderr", io.StringIO()):
            self.assertEqual(cleanup.cleanup(True), 1)
            invoke.assert_not_called()
