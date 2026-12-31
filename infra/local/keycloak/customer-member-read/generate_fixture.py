#!/usr/bin/env python3
"""Generate private import fragments for a disposable Keycloak customer Realm only."""
import argparse
import json
import os
import pathlib
import secrets
import stat
import tempfile
from urllib.parse import urlsplit


def require_private_parent(path):
    if ".." in path.parts or any(ord(c) < 32 or ord(c) == 127 for c in str(path)):
        raise SystemExit("fixture parent must be a real private path")
    path = pathlib.Path(os.path.abspath(path))
    for ancestor in reversed(path.parents):
        entry = ancestor.lstat()
        if not stat.S_ISDIR(entry.st_mode) or entry.st_uid not in (0, os.getuid()):
            raise SystemExit("fixture parent has unsafe ancestry")
        mode = stat.S_IMODE(entry.st_mode)
        if mode & 0o022:
            if ancestor != pathlib.Path("/tmp") or entry.st_uid != 0 or not mode & stat.S_ISVTX:
                raise SystemExit("fixture ancestry is writable by other users")
            immediate_child = ancestor / path.relative_to(ancestor).parts[0]
            child_entry = immediate_child.lstat()
            if (not stat.S_ISDIR(child_entry.st_mode) or child_entry.st_uid != os.getuid()
                    or stat.S_IMODE(child_entry.st_mode) != 0o700):
                raise SystemExit("sticky /tmp requires an owned private immediate child")
    entry = path.lstat()
    if not stat.S_ISDIR(entry.st_mode) or entry.st_uid != os.getuid() or stat.S_IMODE(entry.st_mode) != 0o700:
        raise SystemExit("fixture parent must be owned and mode 0700")
    return path


def require_loopback_origin(value):
    try:
        url = urlsplit(value)
        if (url.scheme != "http" or url.hostname != "127.0.0.1" or not url.port
                or url.username is not None or url.password is not None or url.path
                or url.query or url.fragment or value != f"http://127.0.0.1:{url.port}"):
            raise ValueError()
    except ValueError:
        raise SystemExit("fixture callback origin must be http://127.0.0.1:<port>") from None
    return value


def write_private(directory, filename, content):
    with (directory / filename).open("x", encoding="utf-8") as target:
        json.dump(content, target, indent=2, ensure_ascii=True)
        target.write("\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("private_parent", type=pathlib.Path)
    parser.add_argument("callback_origin", type=require_loopback_origin)
    parser.add_argument("--without-member-read", action="store_true",
                        help="negative control: same audience but omit member.read from token scope")
    args = parser.parse_args()
    if os.getuid() == 0:
        parser.error("run as an unprivileged user")
    os.umask(0o077)
    parent = require_private_parent(args.private_parent)
    fixture = pathlib.Path(tempfile.mkdtemp(prefix="customer-member-read-", dir=parent))
    marker = secrets.token_hex(16)
    origin = args.callback_origin

    # Fragment import uses the fresh Realm's built-in basic/email scopes instead of defining
    # alternative sub, sid, auth_time or email protocol mappers.
    write_private(fixture, "realm.json", {
        "realm": "customer",
        "displayName": f"Disposable member.read fixture {marker}",
        "enabled": True,
        "sslRequired": "external",
        "registrationAllowed": False,
        "verifyEmail": True,
        "loginWithEmailAllowed": True,
        "registrationEmailAsUsername": True,
        "duplicateEmailsAllowed": False,
        "defaultSignatureAlgorithm": "RS256",
        "accessTokenLifespan": 300,
    })
    write_private(fixture, "member-read-scope.json", {
        "name": "member.read",
        "protocol": "openid-connect",
        "attributes": {
            "include.in.token.scope": "false" if args.without_member_read else "true",
            "display.on.consent.screen": "false",
        },
        "protocolMappers": [{
            "name": "member-api audience",
            "protocol": "openid-connect",
            "protocolMapper": "oidc-audience-mapper",
            "config": {
                "included.custom.audience": "member-api",
                "access.token.claim": "true",
                "id.token.claim": "false",
            },
        }],
    })
    write_private(fixture, "storefront-client.json", {
        "clientId": "storefront",
        "enabled": True,
        "protocol": "openid-connect",
        "publicClient": False,
        "clientAuthenticatorType": "client-secret",
        "secret": secrets.token_urlsafe(48),
        "standardFlowEnabled": True,
        "implicitFlowEnabled": False,
        "directAccessGrantsEnabled": False,
        "serviceAccountsEnabled": False,
        "fullScopeAllowed": False,
        "authorizationServicesEnabled": False,
        "consentRequired": False,
        "redirectUris": [origin + "/api/auth/callback/keycloak"],
        "webOrigins": [origin],
        "defaultClientScopes": ["basic", "email", "member.read"],
        "optionalClientScopes": [],
        "attributes": {
            "pkce.code.challenge.method": "S256",
            "post.logout.redirect.uris": origin + "/",
            "backchannel.logout.url": origin + "/api/auth/backchannel-logout",
            "backchannel.logout.session.required": "true",
        },
    })
    # Synthetic, already-verified user isolates the authorization/currentness test from email delivery.
    write_private(fixture, "customer-user.json", {
        "username": "customer-fixture@example.test",
        "email": "customer-fixture@example.test",
        "firstName": "Fixture",
        "lastName": "Customer",
        "enabled": True,
        "emailVerified": True,
        "requiredActions": [],
        "credentials": [{
            "type": "password",
            "value": secrets.token_urlsafe(32),
            "temporary": False,
        }],
    })
    print(f"Created disposable import fragments: {fixture}")


if __name__ == "__main__":
    main()
