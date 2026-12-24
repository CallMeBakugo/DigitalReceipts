#!/bin/sh
# Run privately on the Docker host when pairing the phone.
exec docker exec paperless python manage.py shell -v 0 -c '
from rest_framework.authtoken.models import Token
token = Token.objects.select_related("user").get(user__username="scanpost-mobile")
user = token.user
if (not user.is_active or user.is_staff or user.is_superuser or user.has_usable_password()
        or user.groups.exists() or user.has_perm("documents.delete_document")):
    raise SystemExit("Unsafe service account. Review permissions and run server/provision.py before pairing.")
print(token.key)'
