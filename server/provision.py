"""Run on the Docker host after installing the Nextcloud app. No credentials are printed."""
import json
import subprocess
import sys

def run(args, data=None):
    return subprocess.run(args, input=data, text=True, capture_output=True, check=True).stdout.strip()

cloud_user, paperless_url = sys.argv[1:]
run(["docker","exec","-u","www-data","nextcloud-app","php","occ","user:info",cloud_user])
config = run(["docker","exec","-i","paperless","python","manage.py","shell","-v","0","-c",'''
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
    if not created and (user.has_usable_password() or user.is_staff or user.is_superuser):
        raise RuntimeError("Existing account is not the DigitalReceipts service account.")
    user.set_unusable_password()
    user.save()
    permissions = ["add_document","view_document","delete_document","view_tag","add_tag","view_paperlesstask","view_uisettings"]
    user.user_permissions.add(*Permission.objects.filter(content_type__app_label="documents",codename__in=permissions))
    marker,_=Tag.objects.get_or_create(owner=user,name="Scanpost Inbox", defaults={"is_inbox_tag":False})
    token,_=Token.objects.get_or_create(user=user)
    print(json.dumps({"owner":str(user.pk),"marker":str(marker.pk),"token":token.key}))
'''])
values = json.loads(config)
values.update(destination=cloud_user, paperless=paperless_url, cleanup="disabled")
code = """chdir('/var/www/html');require 'lib/base.php';
$values=json_decode(stream_get_contents(STDIN), true, flags: JSON_THROW_ON_ERROR);
$config=\\OCP\\Server::get(\\OCP\\IAppConfig::class);
foreach($values as $key=>$value){$config->setValueString('scanpost',$key,$value,false,$key==='token');}"""
run(["docker","exec","-i","-u","www-data","nextcloud-app","php","-r",code], json.dumps(values))
print("DigitalReceipts configured. Source cleanup is disabled until archive verification.")
