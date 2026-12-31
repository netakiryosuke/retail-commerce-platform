#!/usr/bin/env python3
"""Local-only real Keycloak OIDC password/OTP probe; no BFF or browser E2E."""
import base64
import hashlib
import hmac
import http.cookiejar
import http.server
from http import HTTPStatus
import ipaddress
import json
import os
import re
from pathlib import Path
import secrets
import shutil
import signal
import socket
import ssl
import stat
import struct
import subprocess
import tempfile
import threading
import time
from enum import Enum
from html.parser import HTMLParser
from urllib.error import HTTPError, URLError
from urllib.parse import parse_qs, urlencode, urljoin, urlsplit
from urllib.request import (build_opener, HTTPRedirectHandler, HTTPSHandler,
                            HTTPCookieProcessor, ProxyHandler, Request)

APP = Path(__file__).resolve().parents[2]
CALLBACK = "https://localhost:3444/api/auth/callback/keycloak"
ROLES = ["search", "status", "detail", "delegated-withdraw"]


def require(condition):
    if not condition:
        raise RuntimeError("Probe assertion failed")


def origin(url):
    parsed = urlsplit(url)
    require(not parsed.username and not parsed.password)
    return parsed.scheme, parsed.hostname, parsed.port


def free_port():
    with socket.socket() as server:
        server.bind(("127.0.0.1", 0))
        return server.getsockname()[1]


def encoded(value):
    return base64.urlsafe_b64encode(value).rstrip(b"=").decode("ascii")


def keycloak_https_origin(issuer):
    parsed = urlsplit(issuer)
    require(origin(issuer) == ("https", "127.0.0.1", parsed.port)
            and parsed.port is not None and parsed.port > 0
            and parsed.path == "/realms/staff" and not parsed.query and not parsed.fragment)
    return origin(issuer)


def certificate_files(work, environment, name, common_name, subject_alt_name):
    cert, key = work / (name + ".crt"), work / (name + ".key")
    subprocess.run([system_program("openssl"), "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                    "-subj", "/CN=" + common_name, "-addext", "subjectAltName=" + subject_alt_name,
                    "-addext", "basicConstraints=critical,CA:FALSE", "-addext", "extendedKeyUsage=serverAuth",
                    "-keyout", str(key), "-out", str(cert)], cwd=work, env=environment,
                   check=True, capture_output=True, timeout=30)
    require(cert.is_file() and key.is_file() and not (key.stat().st_mode & 0o077))
    return cert, key


def pinned_tls_context(*certificates):
    require(bool(certificates))
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    for cert in certificates:
        tls.load_verify_locations(cafile=str(cert))
    require(tls.check_hostname and tls.verify_mode == ssl.CERT_REQUIRED)
    return tls


class LocalRedirect(HTTPRedirectHandler):
    def __init__(self, issuer):
        self.allowed = (keycloak_https_origin(issuer), origin(CALLBACK))

    def redirect_request(self, request, fp, code, msg, headers, newurl):
        require(origin(newurl) in self.allowed)
        if origin(newurl) == origin(CALLBACK):
            require(urlsplit(newurl).path == urlsplit(CALLBACK).path)
        return super().redirect_request(request, fp, code, msg, headers, newurl)


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


class CallbackServer(http.server.ThreadingHTTPServer):
    def handle_error(self, *_):
        pass


class Callback(http.server.BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_GET(self):
        require(self.headers.get("Host") == "localhost:3444")
        require(urlsplit(self.path).path == urlsplit(CALLBACK).path)
        self.send_response(200)
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(b"Local probe callback")


class Forms(HTMLParser):
    def __init__(self, html):
        super().__init__(convert_charrefs=True)
        self.forms = {}
        self.active = None
        self.feed(html)

    def handle_starttag(self, tag, attrs):
        data = dict(attrs)
        if tag == "form":
            self.active = data.get("id")
            if self.active:
                self.forms[self.active] = (data.get("action"), {})
        elif tag == "input" and self.active and data.get("name"):
            if data.get("type") == "hidden" or (
                data.get("type") == "radio" and "checked" in data
            ):
                self.forms[self.active][1][data["name"]] = data.get("value", "")

    def handle_endtag(self, tag):
        if tag == "form":
            self.active = None


def request(opener, url, form=None, body=None, headers=None, method=None):
    headers = dict(headers or {})
    if form is not None:
        data = urlencode(form).encode()
        headers["Content-Type"] = "application/x-www-form-urlencoded"
    elif body is not None:
        data = json.dumps(body).encode()
        headers["Content-Type"] = "application/json"
    else:
        data = None
    try:
        response = opener.open(Request(url, data=data, headers=headers, method=method), timeout=15)
    except HTTPError as error:
        response = error
    with response:
        return response.status, response.geturl(), response.read(2_000_000)


def totp(seed, offset=0):
    counter = int(time.time()) // 30 + offset
    digest = hmac.new(seed.encode("utf-8"), struct.pack(">Q", counter), hashlib.sha1).digest()
    index = digest[-1] & 15
    return f"{(int.from_bytes(digest[index:index + 4], 'big') & 0x7fffffff) % 1000000:06d}"


def next_window():
    time.sleep(30 - (time.time() % 30) + 1)


class EnrollmentReason(Enum):
    START = "enrollment-start"
    LOGIN_RESPONSE = "enrollment-login-response"
    LOGIN_FORM = "enrollment-login-form"
    LOGIN_ACTION = "enrollment-login-action"
    LOGIN_SUBMIT = "enrollment-login-submit"
    TOTP_RESPONSE = "enrollment-totp-response"
    TOTP_FORM = "enrollment-totp-form"
    TOTP_ACTION = "enrollment-totp-action"
    TOTP_SEED = "enrollment-totp-seed"
    TOTP_SUBMIT = "enrollment-totp-submit"
    EXCHANGE = "enrollment-exchange"


class EnrollmentErrorDocument(HTMLParser):
    # Exact English error summaries from Keycloak 26.8.4's base login theme.
    CATEGORIES = {
        "Cannot login, credential setup required.": "credential-setup-required",
        "Authentication requirements not fulfilled": "acr-not-fulfilled",
        "The requested level of authentication has not been satisfied.": "acr-not-fulfilled",
        "Unexpected error when handling authentication request to identity provider.": "authentication-processing-error",
        "Invalid access code.": "invalid-code",
        "Session not active.": "session-not-active",
        "This page is no longer valid, please go back to your application and sign in again": "stale-code",
        "Action expired. Please continue with login now.": "action-expired",
        "Action expired.": "action-expired",
        "Action expired. Please start again.": "action-expired",
        "HTTPS required": "https-required",
        "Realm does not support any credential type.": "no-credential-type",
        "Restart login cookie not found. It may have expired; it may have been deleted or cookies are disabled in your browser. If cookies are disabled then enable them. Click Back to Application to login again.": "restart-cookie-missing",
        "Invalid username or password.": "invalid-credentials",
        "Account is disabled, contact your administrator.": "account-disabled",
        "Login timeout. Please sign in again.": "login-timeout",
        "Your login attempt timed out. Login will start from the beginning.": "login-timeout",
        "An error occurred, please login again through your application.": "invalid-code",
        "Invalid Request": "invalid-request",
        "Invalid redirect uri": "invalid-redirect",
    }

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.in_error = False
        self.in_summary = None
        self.summary = []
        self.category = "unclassified"

    def handle_starttag(self, tag, attrs):
        data = dict(attrs)
        if tag == "div" and data.get("id") == "kc-error-message":
            self.in_error = True
        elif ((self.in_error and tag == "p" and "instruction" in data.get("class", "").split())
              or (tag == "span" and "kc-feedback-text" in data.get("class", "").split())):
            self.in_summary = tag
            self.summary = []

    def handle_data(self, data):
        if self.in_summary:
            self.summary.append(data)

    def handle_endtag(self, tag):
        if tag == self.in_summary:
            category = self.CATEGORIES.get(" ".join("".join(self.summary).split()))
            if category:
                self.category = category
            self.in_summary = None
            self.summary = []
        elif tag == "div" and self.in_error:
            self.in_error = False
            self.in_summary = False
            self.summary = []


def enrollment_response_diagnostic(page):
    # Return only a standard HTTP status or a fixed status class and an allowlisted category.
    status = page[0]
    if type(status) is not int or not 100 <= status <= 599:
        label = "HTTP-unknown"
    else:
        try:
            label = "HTTP-" + str(HTTPStatus(status).value)
        except ValueError:
            label = "HTTP-" + str(status // 100) + "xx"
    document = EnrollmentErrorDocument()
    try:
        document.feed(page[2].decode("utf-8", errors="replace"))
        document.close()
    except Exception:
        return label + " html-unclassified"
    return label + " html-" + document.category


class EnrollmentError(RuntimeError):
    def __init__(self, reason, diagnostic=None):
        self.reason = reason
        self.diagnostic = diagnostic
        super().__init__(reason.value + (" " + diagnostic if diagnostic is not None else ""))


def configure_totp_status(actions):
    if not isinstance(actions, list) or any(not isinstance(action, dict) for action in actions):
        return "invalid-response"
    matching = [action for action in actions if action.get("alias") == "CONFIGURE_TOTP"]
    if not matching:
        return "missing"
    if len(matching) != 1 or matching[0].get("providerId") != "CONFIGURE_TOTP":
        return "invalid-response"
    enabled = matching[0].get("enabled")
    if enabled is True:
        return "enabled"
    if enabled is False:
        return "disabled"
    return "invalid-response"


class Probe:
    def __init__(self, issuer, browser_tls, issuer_tls, keycloak_cert, environment, node, work):
        keycloak_https_origin(issuer)
        self.environment = environment
        self.node = node
        self.work = work
        self.issuer = issuer
        self.root = issuer.rsplit("/realms/", 1)[0]
        self.token_url = issuer + "/protocol/openid-connect/token"
        self.tls = browser_tls
        self.keycloak_cert = keycloak_cert
        self.direct = build_opener(ProxyHandler({}), HTTPSHandler(context=issuer_tls), NoRedirect())
        self.headers = {}

    def admin(self, username, password):
        status, _, body = request(self.direct, self.root + "/realms/master/protocol/openid-connect/token", form={
            "grant_type": "password", "client_id": "admin-cli", "username": username, "password": password,
        })
        require(status == 200)
        self.headers = {"Authorization": "Bearer " + json.loads(body)["access_token"]}

    def admin_request(self, path, body=None, method=None, expected=200):
        status, _, raw = request(self.direct, self.root + "/admin/realms/staff" + path,
                                 body=body, method=method, headers=self.headers)
        require(status == expected)
        return json.loads(raw) if raw else None

    def provision_user(self, username):
        users = self.admin_request("/users?" + urlencode({"username": username, "exact": "true"}))
        require(len(users) == 1 and users[0]["username"] == username)
        path = "/users/" + users[0]["id"]
        self.admin_request(path, {"firstName": "Local", "lastName": "Staff",
                                 "email": username + "@example.test", "requiredActions": ["CONFIGURE_TOTP"]},
                           method="PUT", expected=204)
        password = secrets.token_urlsafe(32)
        self.admin_request(path + "/reset-password", {"type": "password", "value": password, "temporary": False},
                           method="PUT", expected=204)
        return password

    def client_secret(self):
        clients = self.admin_request("/clients?clientId=member-admin")
        require(len(clients) == 1 and clients[0]["clientId"] == "member-admin")
        return self.admin_request("/clients/" + clients[0]["id"] + "/client-secret")["value"]

    def create_negative_client(self):
        client = "local-cross-client-probe"
        secret = secrets.token_urlsafe(32)
        self.admin_request("/clients", {
            "clientId": client, "enabled": True, "protocol": "openid-connect", "publicClient": False,
            "secret": secret, "standardFlowEnabled": True, "directAccessGrantsEnabled": False,
            "implicitFlowEnabled": False, "serviceAccountsEnabled": False, "fullScopeAllowed": False,
            "redirectUris": [CALLBACK], "defaultClientScopes": ["basic", "acr"], "optionalClientScopes": [],
            "attributes": {"pkce.code.challenge.method": "S256", "minimum.acr.value": "2", "default.acr.values": "2"},
            "protocolMappers": [
                {"name": "negative audience", "protocol": "openid-connect", "protocolMapper": "oidc-audience-mapper",
                 "config": {"included.custom.audience": "local-other-api", "access.token.claim": "true",
                            "id.token.claim": "false"}},
                {"name": "real AMR", "protocol": "openid-connect", "protocolMapper": "oidc-amr-mapper",
                 "config": {"access.token.claim": "true", "id.token.claim": "true"}},
            ],
        }, method="POST", expected=201)
        return client, secret

    def start(self, client, acr="2"):
        browser = build_opener(ProxyHandler({}), HTTPCookieProcessor(http.cookiejar.CookieJar()),
                               HTTPSHandler(context=self.tls), LocalRedirect(self.issuer))
        verifier, state, nonce = (secrets.token_urlsafe(32) for _ in range(3))
        url = self.issuer + "/protocol/openid-connect/auth?" + urlencode({
            "client_id": client, "redirect_uri": CALLBACK, "response_type": "code",
            "scope": "openid", "prompt": "login", "acr_values": acr, "state": state, "nonce": nonce,
            "code_challenge": encoded(hashlib.sha256(verifier.encode()).digest()), "code_challenge_method": "S256",
        })
        page = request(browser, url)
        return browser, verifier, state, nonce, page

    @staticmethod
    def forms(page):
        return Forms(page[2].decode("utf-8")).forms

    def submit(self, browser, page, form_id, fields):
        action, hidden = self.forms(page)[form_id]
        require(bool(action))
        url = urljoin(page[1], action)
        require(origin(url) == origin(self.issuer) and urlsplit(url).path.startswith("/realms/staff/login-actions/"))
        return request(browser, url, form={**hidden, **fields})

    @staticmethod
    def callback_code(page, state):
        require(page[0] == 200 and origin(page[1]) == origin(CALLBACK))
        require(urlsplit(page[1]).path == urlsplit(CALLBACK).path)
        query = parse_qs(urlsplit(page[1]).query)
        require(query.get("state") == [state] and "error" not in query and len(query.get("code", [])) == 1)
        return query["code"][0]

    def exchange(self, page, client, secret, verifier, state):
        code = self.callback_code(page, state)
        status, _, body = request(self.direct, self.token_url, form={
            "grant_type": "authorization_code", "client_id": client, "client_secret": secret,
            "redirect_uri": CALLBACK, "code": code, "code_verifier": verifier,
        })
        require(status == 200)
        return json.loads(body)

    def enroll(self, username, password, client, secret):
        reason = EnrollmentReason.START
        try:
            browser, verifier, state, _, page = self.start(client)
            reason = EnrollmentReason.LOGIN_RESPONSE
            require(page[0] == 200)
            reason = EnrollmentReason.LOGIN_FORM
            action, _ = self.forms(page)["kc-form-login"]
            reason = EnrollmentReason.LOGIN_ACTION
            require(bool(action))
            reason = EnrollmentReason.LOGIN_SUBMIT
            page = self.submit(browser, page, "kc-form-login", {"username": username, "password": password})
            reason = EnrollmentReason.TOTP_RESPONSE
            require(page[0] == 200)
            reason = EnrollmentReason.TOTP_FORM
            action, hidden = self.forms(page)["kc-totp-settings-form"]
            reason = EnrollmentReason.TOTP_ACTION
            require(bool(action))
            reason = EnrollmentReason.TOTP_SEED
            seed = hidden["totpSecret"]
            require(bool(seed))
            reason = EnrollmentReason.TOTP_SUBMIT
            page = self.submit(browser, page, "kc-totp-settings-form", {"totp": totp(seed), "userLabel": "Local test"})
            reason = EnrollmentReason.EXCHANGE
            self.exchange(page, client, secret, verifier, state)
            return seed
        except Exception:
            diagnostic = None
            if reason in (EnrollmentReason.LOGIN_RESPONSE, EnrollmentReason.TOTP_RESPONSE):
                diagnostic = enrollment_response_diagnostic(page)
            raise EnrollmentError(reason, diagnostic) from None

    def login(self, username, password, seed, client, secret):
        browser, verifier, state, nonce, page = self.start(client)
        page = self.submit(browser, page, "kc-form-login", {"username": username, "password": password})
        require("kc-otp-login-form" in self.forms(page))
        page = self.submit(browser, page, "kc-otp-login-form", {"otp": totp(seed)})
        return self.exchange(page, client, secret, verifier, state), nonce

    def negatives(self, username, password, seed, secret):
        browser, _, _, _, page = self.start("member-admin")
        page = self.submit(browser, page, "kc-form-login", {"username": username, "password": secrets.token_urlsafe(32)})
        require("kc-form-login" in self.forms(page) and origin(page[1]) == origin(self.issuer))
        browser, _, _, _, page = self.start("member-admin")
        page = self.submit(browser, page, "kc-form-login", {"username": username, "password": password})
        reject = next(f"{code:06d}" for code in range(10) if f"{code:06d}" not in [totp(seed, i) for i in (-1, 0, 1)])
        page = self.submit(browser, page, "kc-otp-login-form", {"otp": reject})
        require("kc-otp-login-form" in self.forms(page) and origin(page[1]) == origin(self.issuer))
        browser, _, _, _, page = self.start("member-admin", acr="1")
        if "kc-form-login" in self.forms(page):
            page = self.submit(browser, page, "kc-form-login", {"username": username, "password": password})
            require("kc-otp-login-form" in self.forms(page) and origin(page[1]) == origin(self.issuer))
        else:
            query = parse_qs(urlsplit(page[1]).query)
            require("code" not in query and ("error" in query or page[0] >= 400))
        for grant in ("password", "client_credentials"):
            status, _, body = request(self.direct, self.token_url, form={
                "grant_type": grant, "client_id": "member-admin", "client_secret": secret,
                "username": username, "password": password,
            })
            require(status >= 400 and "access_token" not in json.loads(body))

    def verify(self, tokens, nonce, mode, roles, client="member-admin", audience="member-admin-api", refreshed=None):
        completed = subprocess.run(
            [str(self.node), "--conditions=react-server", str(APP / "auth/local/verify-staff-token-probe.mjs")],
            cwd=self.work, env=self.environment, text=True, capture_output=True, timeout=30, input=json.dumps({
                "issuer": self.issuer, "ca": self.keycloak_cert.read_text(encoding="ascii"),
                "tokens": tokens, "nonce": nonce, "mode": mode,
                "roles": roles, "client": client, "audience": audience, "refreshed": refreshed,
            }),
        )
        require(completed.returncode == 0)


def private_directory(raw):
    require(not any(ord(character) < 32 or ord(character) == 127 for character in raw))
    path = Path(raw)
    require(path.is_absolute() and ".." not in path.parts and path == path.resolve())
    owner = os.getuid()
    info = path.lstat()
    require(stat.S_ISDIR(info.st_mode) and info.st_uid == owner and stat.S_IMODE(info.st_mode) == 0o700)
    for parent in reversed(path.parents):
        parent_info = parent.lstat()
        require(stat.S_ISDIR(parent_info.st_mode) and parent_info.st_uid in (0, owner))
        mode = stat.S_IMODE(parent_info.st_mode)
        if mode & 0o022:
            require(parent == Path("/tmp") and parent_info.st_uid == 0 and mode & stat.S_ISVTX)
            child = parent / path.relative_to(parent).parts[0]
            child_info = child.lstat()
            require(stat.S_ISDIR(child_info.st_mode) and child_info.st_uid == owner
                    and stat.S_IMODE(child_info.st_mode) == 0o700)
    return path


def private_parent():
    return private_directory(os.environ["TMPDIR"])


def verified_tools():
    tools = private_directory(os.environ["RETAIL_VALIDATION_HOME"])
    require(tools.name == "tools" and tools.parent.name == "release"
            and (tools.parent / "installed.sha256").is_file())
    return tools


class ProbeWorkspace:
    def __init__(self, parent):
        self.parent = parent
        self.path = None
        self.retain = False

    def __enter__(self):
        self.path = Path(tempfile.mkdtemp(prefix="staff-keycloak-probe-", dir=self.parent))
        return self

    def __exit__(self, *_):
        if not self.retain:
            shutil.rmtree(self.path)


def clean_environment(tools, work):
    home, temp = work / "home", work / "tmp"
    home.mkdir(mode=0o700)
    temp.mkdir(mode=0o700)
    java_home = tools / "jdk25"
    node_home = tools / "node-v26.15.1-linux-x64"
    node = node_home / "bin/node"
    java = java_home / "bin/java"
    require(node.is_file() and java.is_file() and node.resolve().is_relative_to(tools)
            and java.resolve().is_relative_to(tools))
    environment = {
        "PATH": f"{java_home}/bin:{node_home}/bin:/usr/bin:/bin",
        "JAVA_HOME": str(java_home), "HOME": str(home), "TMPDIR": str(temp),
        "LANG": "C.UTF-8", "LC_ALL": "C.UTF-8", "TZ": "UTC",
    }
    java_version = subprocess.run([str(java), "-version"], cwd=work, env=environment,
                                  check=True, capture_output=True, text=True, timeout=30)
    require("Temurin-25.0.5.1+2" in java_version.stdout + java_version.stderr)
    node_version = subprocess.run([str(node), "--version"], cwd=work, env=environment,
                                  check=True, capture_output=True, text=True, timeout=30)
    require(node_version.stdout.strip() == "v26.15.1")
    return environment, node


def system_program(name):
    path = shutil.which(name, path="/usr/bin:/bin")
    require(path is not None)
    return path


def in_group(pid, group):
    try:
        return os.getpgid(pid) == group
    except ProcessLookupError:
        return False


class ListenerReason(Enum):
    MEMBERSHIP = "membership"
    NAMESPACE = "namespace"
    FD_PARSE = "fd-parse"
    NATIVE_TABLE = "native-table"
    UNSTABLE = "unstable-snapshot"
    FOREIGN_TARGET = "foreign-target"
    NON_LOOPBACK = "non-loopback"
    TARGET_MISMATCH = "target-mismatch"
    MULTIPLE_TARGETS = "multiple-targets"
    SS_COMMAND = "ss-command"
    SS_PARSE = "ss-parse"
    SS_MISMATCH = "ss-mismatch"
    PROC_ACCESS = "proc-access"


class ListenerProofError(RuntimeError):
    def __init__(self, reason):
        self.reason = reason
        super().__init__(reason.value)


def require_listener(condition, reason):
    if not condition:
        raise ListenerProofError(reason)


def ss_listeners(group, environment, work):
    ss = shutil.which("ss", path="/usr/bin:/bin")
    if ss is None:
        return None
    owned = []
    for protocol, option in (("tcp", "-ltnpH"), ("udp", "-lunpH")):
        result = subprocess.run([ss, option], cwd=work, env=environment,
                                capture_output=True, text=True, timeout=15)
        if result.returncode != 0 or result.stderr.strip():
            message = result.stderr.lower()
            if "netlink" in message and ("operation not permitted" in message or "permission denied" in message):
                # The managed executor can deny netlink even when ss exits zero.
                return None
            raise ListenerProofError(ListenerReason.SS_COMMAND)
        for line in result.stdout.splitlines():
            fields = line.split()
            pids = [int(pid) for pid in re.findall(r"pid=(\d+)", line)]
            if not any(in_group(pid, group) for pid in pids):
                continue
            require_listener(len(fields) > 4, ListenerReason.SS_PARSE)
            try:
                local = fields[3]
                host, raw_port = local.rsplit(":", 1)
                host = host.strip("[]").split("%", 1)[0]
                owned.append((protocol, ipaddress.ip_address(host), int(raw_port)))
            except ValueError:
                raise ListenerProofError(ListenerReason.SS_PARSE) from None
    return owned


class ListenerNotReady(RuntimeError):
    pass


def socket_snapshot(group, proc, get_group, get_session):
    snapshot = {}
    namespaces = set()
    probe_namespace = os.readlink(proc / "self/ns/net")
    for item in proc.iterdir():
        if not item.name.isdecimal():
            continue
        pid = int(item.name)
        try:
            belongs = get_group(pid) == group
        except ProcessLookupError:
            continue
        if not belongs:
            continue
        require_listener(get_session(pid) == group and item.stat().st_uid == os.getuid(), ListenerReason.MEMBERSHIP)
        namespaces.add(os.readlink(item / "ns/net"))
        sockets = set()
        for fd in (item / "fd").iterdir():
            link = os.readlink(fd)
            match = re.fullmatch(r"socket:\[(\d+)\]", link)
            require_listener(not link.startswith("socket:") or match is not None, ListenerReason.FD_PARSE)
            if match:
                inode = int(match.group(1))
                require_listener(inode > 0, ListenerReason.FD_PARSE)
                sockets.add(inode)
        snapshot[pid] = frozenset(sockets)
    require_listener(bool(snapshot), ListenerReason.MEMBERSHIP)
    require_listener(namespaces == {probe_namespace}, ListenerReason.NAMESPACE)
    return snapshot, probe_namespace


def proc_address(value, family):
    raw, port = value.split(":")
    address = bytes.fromhex(raw)
    require_listener(len(address) == (4 if family == 4 else 16) and len(port) == 4, ListenerReason.NATIVE_TABLE)
    # Linux renders each native-endian 32-bit word in hexadecimal.
    if family == 4:
        address = address[::-1]
    else:
        address = b"".join(address[index:index + 4][::-1] for index in range(0, 16, 4))
    return ipaddress.ip_address(address), int(port, 16)


def owned_proc_listeners(proc, snapshot, target_port=None):
    processes, _ = snapshot
    owned_inodes = set().union(*processes.values())
    observed = {}
    target = {}
    # All verified group processes share the probe's namespace; foreign sockets are considered only at the target port.
    net = proc / str(min(processes)) / "net"
    for protocol, family, table in (("tcp", 4, "tcp"), ("tcp", 6, "tcp6"),
                                    ("udp", 4, "udp"), ("udp", 6, "udp6")):
        lines = (net / table).read_text(encoding="ascii").splitlines()
        require_listener(bool(lines) and "local_address" in lines[0].split(), ListenerReason.NATIVE_TABLE)
        for line in lines[1:]:
            fields = line.split()
            require_listener(len(fields) >= 10, ListenerReason.NATIVE_TABLE)
            inode = int(fields[9])
            if protocol == "tcp" and fields[3] != "0A":
                continue
            if inode not in owned_inodes:
                if protocol != "tcp" or target_port is None or int(fields[1].rsplit(":", 1)[1], 16) != target_port:
                    continue
            address, port = proc_address(fields[1], family)
            if protocol == "udp" and port == 0:
                continue
            listener = (protocol, address, port)
            if protocol == "tcp" and port == target_port:
                require_listener(inode not in target or target[inode] == listener, ListenerReason.NATIVE_TABLE)
                target[inode] = listener
            if inode in owned_inodes:
                require_listener(inode not in observed or observed[inode] == listener, ListenerReason.NATIVE_TABLE)
                observed[inode] = listener
    return observed, target


def procfs_listeners(group, proc=Path("/proc"), get_group=os.getpgid, get_session=os.getsid, target_port=None):
    # A disappearing fd/process is a race, not evidence of no listener. Require a stable double snapshot.
    for _ in range(5):
        try:
            first = socket_snapshot(group, proc, get_group, get_session)
            observed = owned_proc_listeners(proc, first, target_port)
            second = socket_snapshot(group, proc, get_group, get_session)
            if first == second:
                repeated = owned_proc_listeners(proc, second, target_port)
                third = socket_snapshot(group, proc, get_group, get_session)
                if second == third and observed == repeated:
                    owned_inodes = set().union(*first[0].values())
                    require_listener(observed[1].keys() <= owned_inodes, ListenerReason.FOREIGN_TARGET)
                    return list(observed[0].values())
        except (FileNotFoundError, ProcessLookupError):
            pass
        except (ValueError, IndexError):
            raise ListenerProofError(ListenerReason.NATIVE_TABLE) from None
        except OSError:
            raise ListenerProofError(ListenerReason.PROC_ACCESS) from None
        time.sleep(0.1)
    raise ListenerProofError(ListenerReason.UNSTABLE)


def normalized_target(listener, port):
    protocol, address, local_port = listener
    expected = ipaddress.ip_address("127.0.0.1")
    if (protocol == "tcp" and local_port == port and isinstance(address, ipaddress.IPv6Address)
            and address.ipv4_mapped == expected):
        return protocol, expected, local_port
    return listener


def checked_listeners(owned, port, allow_pending=False):
    expected = ("tcp", ipaddress.ip_address("127.0.0.1"), port)
    for _, address, _ in owned:
        if isinstance(address, ipaddress.IPv6Address) and address.ipv4_mapped is not None:
            require_listener(address.ipv4_mapped.is_loopback, ListenerReason.NON_LOOPBACK)
        else:
            require_listener(address.is_loopback, ListenerReason.NON_LOOPBACK)
    targets = [normalized_target(listener, port) for listener in owned
               if listener[0] == "tcp" and listener[2] == port]
    if not targets and allow_pending:
        raise ListenerNotReady()
    require_listener(len(targets) <= 1, ListenerReason.MULTIPLE_TARGETS)
    require_listener(targets == [expected], ListenerReason.TARGET_MISMATCH)


def verify_loopback_listeners(group, port, environment, work, allow_pending=False):
    owned = procfs_listeners(group, target_port=port)
    checked_listeners(owned, port, allow_pending=allow_pending)
    supplemental = ss_listeners(group, environment, work)
    if supplemental is None:
        return "procfs"
    try:
        checked_listeners(supplemental, port)
    except ListenerProofError:
        raise ListenerProofError(ListenerReason.SS_MISMATCH) from None
    # ss may omit connected bound UDP sockets; the mandatory procfs proof covers them.
    require_listener({normalized_target(listener, port) for listener in supplemental}
                     <= {normalized_target(listener, port) for listener in owned}, ListenerReason.SS_MISMATCH)
    return "procfs+ss"


def leader_status(pid, proc=Path("/proc")):
    entry = proc / str(pid)
    require(entry.stat().st_uid == os.getuid())
    raw = (entry / "stat").read_text(encoding="ascii")
    end = raw.rfind(")")
    require(end > 0 and int(raw.split(" ", 1)[0]) == pid)
    fields = raw[end + 2:].split()
    require(len(fields) > 19)
    # stat fields 5, 6 and 22 are process group, session and start time.
    group, session, started = int(fields[2]), int(fields[3]), int(fields[19])
    require(group == pid and session == pid and started > 0)
    return (pid, group, session, started), fields[0]


def verify_leader(identity):
    actual, state = leader_status(identity[0])
    require(actual == identity)
    return state


def process_running(identity):
    verify_leader(identity)
    # WNOWAIT preserves the original leader (even if exited), so its PGID cannot be reused.
    return os.waitid(os.P_PID, identity[0], os.WEXITED | os.WNOHANG | os.WNOWAIT) is None


def group_members(identity, proc=Path("/proc")):
    verify_leader(identity)
    group = identity[1]
    members = set()
    for item in proc.iterdir():
        if not item.name.isdecimal():
            continue
        pid = int(item.name)
        try:
            if os.getpgid(pid) != group:
                continue
            require(os.getsid(pid) == identity[2] and item.stat().st_uid == os.getuid())
            members.add(pid)
        except (ProcessLookupError, FileNotFoundError):
            # The identity of the unreaped leader still prevents any group-ID reuse.
            continue
    require(identity[0] in members)
    return members


def signal_owned_group(identity, signum):
    verify_leader(identity)
    os.killpg(identity[1], signum)


def stop_owned_group(process, identity):
    if process is None:
        return
    require(identity is not None and process.pid == identity[0])
    # Do not poll/wait/reap the leader until it is the sole remaining exited group member.
    for signum, timeout in ((signal.SIGTERM, 30), (signal.SIGKILL, 10)):
        if group_members(identity) == {identity[0]} and not process_running(identity):
            process.wait(timeout=10)
            return
        signal_owned_group(identity, signum)
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if group_members(identity) == {identity[0]} and not process_running(identity):
                process.wait(timeout=10)
                return
            time.sleep(0.1)
    # Identity or complete termination could not be proven; caller retains the fixture.
    require(False)


def main():
    stage = "environment"
    process = None
    identity = None
    callback = None
    try:
        tools = verified_tools()
        source = tools / "keycloak-26.8.4"
        require(source == source.resolve() and (source / "bin/kc.sh").is_file())
        source_data = source / "data"
        require(not source_data.exists() or (source_data.is_dir() and not any(source_data.iterdir())))
        require(bool(system_program("openssl")))
        with ProbeWorkspace(private_parent()) as workspace:
            work = workspace.path
            environment, node = clean_environment(tools, work)
            own_keycloak = work / "keycloak"
            shutil.copytree(source, own_keycloak)
            data = own_keycloak / "data"
            require(not data.exists() or not any(data.iterdir()))
            (data / "import").mkdir(parents=True, exist_ok=True)
            shutil.copyfile(APP / "auth/local/staff-realm.json", data / "import/staff-realm.json")
            cert, key = certificate_files(work, environment, "callback", "localhost", "DNS:localhost")
            keycloak_cert, keycloak_key = certificate_files(
                work, environment, "keycloak", "127.0.0.1", "IP:127.0.0.1")
            issuer_tls = pinned_tls_context(keycloak_cert)
            browser_tls = pinned_tls_context(keycloak_cert, cert)
            callback = CallbackServer(("127.0.0.1", 3444), Callback)
            require(callback.server_address == ("127.0.0.1", 3444))
            server_tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            server_tls.load_cert_chain(cert, key)
            callback.socket = server_tls.wrap_socket(callback.socket, server_side=True)
            require(callback.socket.getsockname() == ("127.0.0.1", 3444)
                    and callback.socket.getsockopt(socket.SOL_SOCKET, socket.SO_ACCEPTCONN) == 1)
            threading.Thread(target=callback.serve_forever, daemon=True).start()
            try:
                stage = "Keycloak version and launch"
                executable = str(own_keycloak / "bin/kc.sh")
                version = subprocess.run([executable, "--version"], cwd=work, env=environment,
                                         check=True, capture_output=True, text=True, timeout=30)
                require("26.8.4" in version.stdout + version.stderr)
                port = free_port()
                issuer = f"https://127.0.0.1:{port}/realms/staff"
                username, password = "probe-" + secrets.token_hex(8), secrets.token_urlsafe(32)
                keycloak_environment = {**environment, "KC_BOOTSTRAP_ADMIN_USERNAME": username,
                                        "KC_BOOTSTRAP_ADMIN_PASSWORD": password, "KC_DB": "dev-file"}
                process = subprocess.Popen([executable, "start-dev", "--import-realm", "--http-host=127.0.0.1",
                                            "--http-enabled=false", f"--https-port={port}",
                                            f"--hostname=https://127.0.0.1:{port}",
                                            f"--https-certificate-file={keycloak_cert}",
                                            f"--https-certificate-key-file={keycloak_key}",
                                            "--health-enabled=false", "--metrics-enabled=false"],
                                           cwd=own_keycloak, env=keycloak_environment, stdout=subprocess.DEVNULL,
                                           stderr=subprocess.DEVNULL, start_new_session=True)
                identity, _ = leader_status(process.pid)
                probe = Probe(issuer, browser_tls, issuer_tls, keycloak_cert, environment, node, work)
                deadline = time.monotonic() + 180
                while time.monotonic() < deadline:
                    require(process_running(identity))
                    stage = "Keycloak TLS listener proof before readiness"
                    try:
                        proof = verify_loopback_listeners(identity[1], port, environment, work, allow_pending=True)
                    except ListenerNotReady:
                        time.sleep(2)
                        continue
                    stage = "Keycloak runtime and import"
                    try:
                        status, _, body = request(probe.direct, issuer + "/.well-known/openid-configuration")
                        if status == 200:
                            require(json.loads(body)["issuer"] == issuer)
                            break
                    except URLError as error:
                        if isinstance(error.reason, ssl.SSLError):
                            stage = "Keycloak TLS certificate verification"
                            raise RuntimeError("TLS verification failed") from None
                    except ssl.SSLError:
                        stage = "Keycloak TLS certificate verification"
                        raise RuntimeError("TLS verification failed") from None
                    except OSError:
                        pass
                    time.sleep(2)
                else:
                    require(False)
                stage = "Keycloak listener proof"
                require(process_running(identity))
                proof = verify_loopback_listeners(identity[1], port, environment, work)
                print("Keycloak 26.8.4: fresh HTTPS staff issuer and owned loopback listeners confirmed via", proof, flush=True)
                stage = "synthetic credentials"
                probe.admin(username, password)
                stage = "OTP required-action provider"
                provider_status = configure_totp_status(probe.admin_request("/authentication/required-actions"))
                print("Keycloak CONFIGURE_TOTP provider:", provider_status, flush=True)
                require(provider_status == "enabled")
                stage = "synthetic credentials"
                realm = probe.admin_request("")
                require(realm["otpPolicyType"] == "totp" and realm["otpPolicyAlgorithm"] == "HmacSHA1"
                        and realm["otpPolicyDigits"] == 6 and realm["otpPolicyPeriod"] == 30)
                secret = probe.client_secret()
                reader = "local-member-reader"
                reader_password = probe.provision_user(reader)
                delegated = "local-member-withdrawal"
                delegated_password = probe.provision_user(delegated)
                no_role = "local-staff-no-member-role"
                no_role_password = probe.provision_user(no_role)
                stage = "OTP enrollment"
                reader_seed = probe.enroll(reader, reader_password, "member-admin", secret)
                delegated_seed = probe.enroll(delegated, delegated_password, "member-admin", secret)
                no_role_seed = probe.enroll(no_role, no_role_password, "member-admin", secret)
                stage = "fresh MFA and refresh"
                next_window()
                tokens, nonce = probe.login(reader, reader_password, reader_seed, "member-admin", secret)
                status, _, body = request(probe.direct, probe.token_url, form={
                    "grant_type": "refresh_token", "client_id": "member-admin", "client_secret": secret,
                    "refresh_token": tokens["refresh_token"],
                })
                require(status == 200)
                probe.verify(tokens, nonce, "positive", ROLES[:3], refreshed=json.loads(body))
                tokens, nonce = probe.login(delegated, delegated_password, delegated_seed, "member-admin", secret)
                probe.verify(tokens, nonce, "positive", ROLES)
                stage = "Keycloak listener proof after positive MFA"
                require(process_running(identity))
                verify_loopback_listeners(identity[1], port, environment, work)
                print("Fresh password+OTP, signed staff claims and refresh confirmed", flush=True)
                stage = "negative credential and weak ACR cases"
                probe.negatives(reader, reader_password, reader_seed, secret)
                stage = "no-role actual signed token"
                tokens, nonce = probe.login(no_role, no_role_password, no_role_seed, "member-admin", secret)
                probe.verify(tokens, nonce, "negative", [])
                stage = "cross-client actual signed token"
                client, other_secret = probe.create_negative_client()
                next_window()
                tokens, nonce = probe.login(reader, reader_password, reader_seed, client, other_secret)
                probe.verify(tokens, nonce, "negative", [], client=client, audience="local-other-api")
                stage = "Keycloak listener proof after negative MFA"
                require(process_running(identity))
                verify_loopback_listeners(identity[1], port, environment, work)
                print("Wrong credentials, weak ACR, direct grants, no-role and other client rejected", flush=True)
            finally:
                try:
                    workspace.retain = process is not None
                    stop_owned_group(process, identity)
                    workspace.retain = False
                except BaseException:
                    stage = "owned process cleanup; private fixture retained"
                    raise
                finally:
                    callback.shutdown()
                    callback.server_close()
    except Exception as error:
        if isinstance(error, EnrollmentError):
            reason = str(error)
        elif isinstance(error, ListenerProofError):
            reason = error.reason.value
        else:
            reason = type(error).__name__
        print("Staff probe failed at stage:", stage, "-", reason, flush=True)
        raise SystemExit(1) from None


if __name__ == "__main__":
    main()
