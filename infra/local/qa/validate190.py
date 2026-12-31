#!/usr/bin/env python3
"""Opt-in #190 real-system QA. Reconstructed, not the original evidence artifact.

Use only a disposable checkout with Node dependencies installed and a completed
production build. Requires the pinned bootstrap tool environment: PostgreSQL,
Keycloak, Java, Node, openssl, certutil, Python Playwright and Chromium headless. Use --pg-lib to scope extracted shared libraries to PostgreSQL.
Run only in a private isolated local environment; all fixture destinations are loopback.
No real database, realm, user, cookie or token is accepted. See --help. A successful run prints only fixed assertion labels.
"""
import argparse
import contextlib
import email
import email.policy
import http.client
import http.server
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import socketserver
import ssl
import subprocess
import tempfile
import threading
import time
import urllib.parse
import uuid

COOKIE = "__Secure-authjs.session-token"
HOST = "127.0.0.1"


class FixtureFailure(Exception):
    pass


def require(condition, label):
    if not condition:
        raise FixtureFailure(label)


def port():
    with socket.socket() as sock:
        sock.bind((HOST, 0))
        return sock.getsockname()[1]


def wait_for(check, label, seconds=120):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            if check():
                return
        except (OSError, http.client.HTTPException):
            pass
        time.sleep(0.25)
    raise FixtureFailure(label)


def request(endpoint, path, method="GET", body=None, headers=None, ca=None):
    parsed = urllib.parse.urlsplit(endpoint)
    require(parsed.hostname == "localhost", "non-loopback request refused")
    if parsed.scheme == "https":
        conn = http.client.HTTPSConnection(HOST, parsed.port, timeout=10,
                                          context=ssl.create_default_context(cafile=str(ca)))
    else:
        conn = http.client.HTTPConnection(HOST, parsed.port, timeout=10)
    # TLS SAN covers localhost and 127.0.0.1; the application origin is localhost.
    try:
        conn.request(method, path, body, {"Host": parsed.netloc, **(headers or {})})
        res = conn.getresponse()
        return res.status, dict(res.getheaders()), res.read()
    finally:
        conn.close()


def run(args, env, cwd=None, input_text=None):
    result = subprocess.run([str(x) for x in args], cwd=cwd, env=env,
                            input=input_text, text=True, capture_output=True,
                            timeout=240)
    # Never emit child stderr/stdout, command line, SQL or transient credentials.
    require(result.returncode == 0, "command failed: " + Path(args[0]).name)
    return result.stdout.strip()


def child(args, env, stack, cwd=None, tls_failure=None):
    p = subprocess.Popen([str(x) for x in args], cwd=cwd, env=env,
                         stdout=subprocess.PIPE if tls_failure is not None else subprocess.DEVNULL,
                         stderr=subprocess.STDOUT if tls_failure is not None else subprocess.DEVNULL,
                         start_new_session=True)
    if tls_failure is not None:
        def scan():
            # Classify TLS failures in memory; never emit or save raw log text.
            for line in p.stdout:
                if re.search(rb"PKIX|SSLHandshakeException|certificate_unknown|unable to find valid certification path",
                             line, re.IGNORECASE):
                    tls_failure.set()
        threading.Thread(target=scan, daemon=True).start()
    def stop():
        if p.poll() is None:
            os.killpg(p.pid, 15)
            try:
                p.wait(15)
            except subprocess.TimeoutExpired:
                os.killpg(p.pid, 9)
                p.wait()
    stack.callback(stop)
    return p


def serve(server, stack):
    threading.Thread(target=server.serve_forever, daemon=True).start()
    stack.callback(server.server_close)
    stack.callback(server.shutdown)


class SMTP(socketserver.StreamRequestHandler):
    def handle(self):
        self.connection.settimeout(20)
        self.wfile.write(b"220 localhost synthetic SMTP sink\r\n")
        greeted = sender_seen = recipient_seen = False
        while line := self.rfile.readline(4096):
            if len(line) >= 4096 or not line.endswith(b"\r\n"):
                self.wfile.write(b"500 invalid line\r\n")
                return
            command = line[:-2].upper()
            if command.startswith((b"EHLO ", b"HELO ")):
                greeted, sender_seen, recipient_seen = True, False, False
                reply = b"250-localhost\r\n250 SIZE 262144\r\n"
            elif greeted and not sender_seen and re.fullmatch(
                    rb"MAIL FROM:<FIXTURE@EXAMPLE.INVALID>(?: SIZE=[0-9]+)?", command):
                sender_seen = True
                reply = b"250 OK\r\n"
            elif sender_seen and not recipient_seen and command == (
                    b"RCPT TO:<" + self.server.recipient.upper().encode("ascii") + b">"):
                recipient_seen = True
                reply = b"250 OK\r\n"
            elif command == b"DATA" and sender_seen and recipient_seen:
                self.wfile.write(b"354 end with dot on a line\r\n")
                message = bytearray()
                while True:
                    item = self.rfile.readline(256 * 1024 + 1)
                    if not item or not item.endswith(b"\r\n"):
                        return  # never publish an incomplete message
                    if item == b".\r\n":
                        break
                    data = item[1:] if item.startswith(b"..") else item
                    if len(message) + len(data) > 256 * 1024:
                        self.wfile.write(b"552 fixture limit exceeded\r\n")
                        return
                    message.extend(data)
                with self.server.capture_lock:
                    if len(self.server.messages) >= 20:
                        self.wfile.write(b"552 capture limit exceeded\r\n")
                        return
                    self.server.messages.append(bytes(message))
                sender_seen = recipient_seen = False
                reply = b"250 stored locally\r\n"
            elif command == b"RSET" and greeted:
                sender_seen = recipient_seen = False
                reply = b"250 OK\r\n"
            elif command == b"NOOP" and greeted:
                reply = b"250 OK\r\n"
            elif command == b"QUIT":
                self.wfile.write(b"221 bye\r\n")
                return
            else:
                reply = b"503 unsupported command or invalid sequence\r\n"
            self.wfile.write(reply)


class FixtureSMTPServer(socketserver.ThreadingTCPServer):
    daemon_threads = True

    def handle_error(self, *_):
        # Never emit a handler traceback or request details containing mail.
        pass

    def last_message(self):
        with self.capture_lock:
            return self.messages[-1] if self.messages else None


def loopback_listener_ready(process, expected_port):
    # A child launched with start_new_session owns this process group/session.
    # Inspect sockets only of its current-user members, never unrelated services.
    require(process.poll() is None, "fixture process stopped")
    sockets = set()
    for entry in Path("/proc").iterdir():
        if not entry.name.isdigit():
            continue
        pid = int(entry.name)
        try:
            if os.getpgid(pid) != process.pid or os.getsid(pid) != process.pid:
                continue
            require(entry.stat().st_uid == os.getuid(), "fixture process ownership changed")
            for link in (entry / "fd").iterdir():
                try:
                    target = os.readlink(link)
                except FileNotFoundError:
                    continue
                if target.startswith("socket:["):
                    sockets.add(target[8:-1])
        except (FileNotFoundError, ProcessLookupError):
            continue
    matches = []
    for filename in ("tcp", "tcp6"):
        table = Path("/proc") / str(process.pid) / "net" / filename
        for line in table.read_text().splitlines()[1:]:
            fields = line.split()
            if len(fields) >= 10 and fields[3] == "0A" and fields[9] in sockets:
                address, port_hex = fields[1].split(":")
                require(address in ("0100007F", "0000000000000000FFFF00000100007F"),
                        "fixture process has a non-loopback listener")
                matches.append(int(port_hex, 16))
    require(not matches or matches == [expected_port], "unexpected fixture listener")
    return matches == [expected_port]


def certificate(root, name, env):
    ca, cakey = root / (name + ".ca"), root / (name + ".ca.key")
    cert, key, csr = [root / (name + suffix) for suffix in (".crt", ".key", ".csr")]
    extension = root / (name + ".ext")
    extension.write_text("subjectAltName=DNS:localhost,IP:127.0.0.1\nextendedKeyUsage=serverAuth\n")
    run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
         "-subj", "/CN=" + name, "-keyout", cakey, "-out", ca], env)
    run(["openssl", "req", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=localhost",
         "-keyout", key, "-out", csr], env)
    run(["openssl", "x509", "-req", "-in", csr, "-CA", ca, "-CAkey", cakey,
         "-CAcreateserial", "-days", "1", "-extfile", extension, "-out", cert], env)
    return ca, cert, key


def proxy(next_port, tls, stack):
    class Proxy(http.server.BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass
        def forward(self):
            # Fixed forwarded origin, no arbitrary upstream or forwarded host.
            origin = "localhost:" + str(self.server.server_port)
            headers = {k: v for k, v in self.headers.items()
                       if k.lower() not in ("host", "connection", "transfer-encoding",
                                            "accept-encoding", "x-forwarded-host",
                                            "x-forwarded-port", "x-forwarded-proto")}
            headers.update({"Host": origin, "X-Forwarded-Host": origin,
                            "X-Forwarded-Proto": "https",
                            "X-Forwarded-Port": str(self.server.server_port),
                            "Accept-Encoding": "identity"})
            count = int(self.headers.get("Content-Length", "0"))
            conn = http.client.HTTPConnection(HOST, next_port, timeout=30)
            try:
                conn.request(self.command, self.path, self.rfile.read(count), headers)
                res = conn.getresponse()
                data = res.read()
                self.send_response(res.status)
                for k, v in res.getheaders():
                    if k.lower() not in ("transfer-encoding", "connection", "content-length"):
                        self.send_header(k, v)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                if self.path == "/api/auth/backchannel-logout":
                    self.server.bcl.append(res.status)
            finally:
                conn.close()
        do_GET = do_POST = forward
    server = http.server.ThreadingHTTPServer((HOST, 0), Proxy)
    server.bcl = []
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(tls[1], tls[2])
    server.socket = context.wrap_socket(server.socket, server_side=True)
    stack.callback(server.server_close)
    return server


class Database:
    def __init__(self, root, name, env, stack, share):
        self.data = root / name
        self.port = port()
        self.password = secrets.token_hex(24)
        self.env = {**env, "PGHOST": HOST, "PGPORT": str(self.port),
                    "PGUSER": "fixture_admin", "PGPASSWORD": self.password}
        password_file = root / (name + ".pw")
        password_file.write_text(self.password)
        run(["initdb", "-D", self.data, "-L", share, "-U", "fixture_admin",
             "--auth-local=reject", "--auth-host=scram-sha-256", "--pwfile", password_file,
             "--locale=C", "-E", "UTF8"], env)
        password_file.unlink()
        control = run(["pg_controldata", self.data], {**self.env, "LC_ALL": "C"})
        match = re.search(r"^Database system identifier:\s*([0-9]+)$", control, re.MULTILINE)
        require(match is not None, "fixture system identifier unavailable")
        self.system_id = match.group(1)
        stack.callback(self.stop)
        self.start()
    def start(self):
        run(["pg_ctl", "-D", self.data, "-l", self.data / "fixture.log",
             "-o", f"-h {HOST} -p {self.port} -k ''", "-w", "start"], self.env)
    def stop(self):
        if (self.data / "postmaster.pid").exists():
            run(["pg_ctl", "-D", self.data, "-w", "-m", "fast", "stop"], self.env)
    def guard(self, db):
        # Values are generated fixture paths/IDs; psql's quoted variable syntax
        # avoids interpreting them as SQL. Guard precedes mutations on this same
        # connection, including immediately after the known bootstrap reconnect.
        require(db in ("postgres", "storefront_auth", "kc"), "unexpected fixture database")
        return """SELECT current_setting('data_directory') = :'expected_dir'
 AND current_user = 'fixture_admin'
 AND host(inet_server_addr()) = '127.0.0.1'
 AND current_setting('port') = :'expected_port'
 AND (SELECT system_identifier::text FROM pg_control_system()) = :'expected_system'
 AND current_database() = '""" + db + """' AS fixture_ok \\gset
\\if :fixture_ok
\\else
SELECT 1 / 0;
\\endif
"""
    def checked_psql(self, db, script, extra=(), cwd=None):
        return run(["psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1", "-d", db,
                    "-v", "expected_dir=" + str(self.data),
                    "-v", "expected_port=" + str(self.port),
                    "-v", "expected_system=" + self.system_id, *extra],
                   self.env, cwd=cwd, input_text=self.guard(db) + script + "\n")
    def sql(self, sql, db="postgres"):
        return self.checked_psql(db, sql)
    def file(self, file, db="postgres", extra=()):
        # Read the committed script unchanged; add connection guards to the
        # transient stdin wrapper, preserving relative migration include paths.
        script = file.read_text()
        reconnect = "\\connect storefront_auth"
        if file.name == "init-local.sql":
            require(script.count(reconnect) == 1, "unexpected fixture reconnect")
            script = script.replace(reconnect + "\n", reconnect + "\n" + self.guard("storefront_auth"))
        else:
            require(not re.search(r"^\s*\\(?:connect|c)\s", script, re.MULTILINE),
                    "unexpected operation reconnect")
        self.checked_psql(db, script, extra=extra, cwd=file.parent)
    def url(self, user, password, db):
        return f"postgresql://{user}:{password}@{HOST}:{self.port}/{db}"


def main(args):
    from playwright.sync_api import sync_playwright

    storefront = args.storefront.resolve(strict=True)
    require((storefront / ".next/BUILD_ID").is_file(), "production build required")
    require((storefront / "node_modules/next-auth").is_dir(), "npm ci required")
    require(not any(storefront.glob(".env*")), "checkout contains environment files")
    # Select only bootstrap/tool variables; never inherit credentials/proxy/app env.
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "LANG",
                                      "LC_ALL", "SYSTEMROOT") if k in os.environ}
    with tempfile.TemporaryDirectory(prefix="storefront-qa-") as directory, contextlib.ExitStack() as stack:
        root = Path(directory)
        home = root / "home"
        home.mkdir(mode=0o700)
        env.update(HOME=str(home), TMPDIR=directory, NEXT_TELEMETRY_DISABLED="1",
                   NO_PROXY="localhost,127.0.0.1")
        require(run(["node", "--version"], env) == "v26.15.1", "wrong Node version")
        pg_env = {**env, "LD_LIBRARY_PATH": str(args.pg_lib.resolve(strict=True))}
        require(re.match(r"^postgres \(PostgreSQL\) 17\.12(?:\s|$)", run(["postgres", "--version"], pg_env)) is not None,
                "wrong PostgreSQL version")
        require("26.8.4" in run([args.keycloak / "bin/kc.sh", "--version"], env),
                "wrong Keycloak version")
        require("156.0.8078.79" in run([args.chromium, "--version"], env), "wrong Chromium version")
        good = certificate(root, "trusted-fixture", env)
        bad = certificate(root, "untrusted-fixture", env)
        nss = home / ".pki/nssdb"
        nss.mkdir(parents=True)
        run(["certutil", "-N", "-d", "sql:" + str(nss), "--empty-password"], env)
        run(["certutil", "-A", "-d", "sql:" + str(nss), "-n", "fixture", "-t", "CT,C,C",
             "-i", good[0]], env)

        pg = Database(root, "storefront-db", pg_env, stack, args.pg_share)
        key_pg = Database(root, "keycloak-db", pg_env, stack, args.pg_share)
        app_pw, key_pw = secrets.token_hex(24), secrets.token_hex(24)
        pg.file(storefront / "db/init-local.sql", extra=("-v", "app_password=" + app_pw))
        app_url = pg.url("storefront_auth_app", app_pw, "storefront_auth")
        admin_url = pg.url("fixture_admin", pg.password, "storefront_auth")
        pg.sql("SELECT 1", "storefront_auth")
        run(["npm", "run", "test:postgres"], {**env,
            "STOREFRONT_AUTH_TEST_DATABASE_URL": app_url,
            "STOREFRONT_AUTH_TEST_ADMIN_DATABASE_URL": admin_url}, storefront)
        print("PASS committed real PostgreSQL integration suite", flush=True)
        # Isolate browser scenarios from the integration suite's gate/rows.
        pg.stop()
        pg = Database(root, "browser-db", pg_env, stack, args.pg_share)
        pg.file(storefront / "db/init-local.sql", extra=("-v", "app_password=" + app_pw))
        app_url = pg.url("storefront_auth_app", app_pw, "storefront_auth")
        require(pg.sql("SELECT NOT rolsuper FROM pg_roles WHERE rolname='storefront_auth_app'") == "t",
                "app role is superuser")
        key_pg.sql(f"CREATE ROLE kc LOGIN PASSWORD '{key_pw}';")
        key_pg.sql("CREATE DATABASE kc OWNER kc;")

        smtp = FixtureSMTPServer((HOST, 0), SMTP)
        smtp.messages = []
        smtp.capture_lock = threading.Lock()
        stack.callback(smtp.server_close)
        next_port, kc_port = port(), port()
        trusted, untrusted = proxy(next_port, good, stack), proxy(next_port, bad, stack)
        origin = "https://localhost:" + str(trusted.server_port)
        bad_origin = "https://localhost:" + str(untrusted.server_port)
        key_origin = "http://localhost:" + str(kc_port)
        issuer = key_origin + "/realms/customer"
        cookie_key, vault_key, client_key = [secrets.token_urlsafe(32) for _ in range(3)]
        user_pw, admin_pw = secrets.token_hex(24), secrets.token_hex(24)
        username = "qa-" + secrets.token_hex(8)
        address = username + "@example.invalid"
        smtp.recipient = address
        serve(smtp, stack)
        user_id = str(uuid.uuid4())
        kc = root / "keycloak"
        # Never copy a pre-existing Keycloak data directory or custom providers.
        # Configuration comes exclusively from fixture environment and realm.
        kc.mkdir()
        for name in ("bin", "lib", "themes"):
            shutil.copytree(args.keycloak / name, kc / name)
        (kc / "conf").mkdir()
        (kc / "providers").mkdir()
        realm = {
            "realm": "customer", "enabled": True, "sslRequired": "none",
            "verifyEmail": True, "revokeRefreshToken": True, "refreshTokenMaxReuse": 0,
            "accessTokenLifespan": 120, "smtpServer": {"host": HOST,
                "port": str(smtp.server_address[1]), "from": "fixture@example.invalid"},
            "clients": [{"clientId": "storefront", "enabled": True, "publicClient": False,
                "secret": client_key, "standardFlowEnabled": True,
                "directAccessGrantsEnabled": False, "redirectUris": [origin + "/api/auth/callback/keycloak"],
                "attributes": {"post.logout.redirect.uris": origin + "/",
                    "backchannel.logout.url": origin + "/api/auth/backchannel-logout",
                    "backchannel.logout.session.required": "true", "pkce.code.challenge.method": "S256"},
                "protocolMappers": [{"name": "member audience", "protocol": "openid-connect",
                    "protocolMapper": "oidc-audience-mapper", "config": {
                        "included.custom.audience": "member-api", "id.token.claim": "false",
                        "access.token.claim": "true"}}]}],
            "users": [{"id": user_id, "username": username, "email": address, "enabled": True,
                       "firstName": "Fixture", "lastName": "Customer", "emailVerified": False,
                       "credentials": [{"type": "password", "value": user_pw, "temporary": False}]}]
        }
        imports = kc / "data/import"
        imports.mkdir(parents=True, exist_ok=True)
        (imports / "customer-realm.json").write_text(json.dumps(realm))
        key_pg.sql("SELECT 1", "kc")
        tls_failure = threading.Event()
        keycloak_process = child([kc / "bin/kc.sh", "start-dev", "--import-realm"], {
            **env, "KC_HTTP_HOST": HOST, "KC_HTTP_PORT": str(kc_port),
            "KC_HOSTNAME": key_origin, "KC_DB": "postgres",
            "KC_HEALTH_ENABLED": "false", "KC_METRICS_ENABLED": "false",
            "KC_DB_URL": f"jdbc:postgresql://{HOST}:{key_pg.port}/kc",
            "KC_DB_USERNAME": "kc", "KC_DB_PASSWORD": key_pw,
            "KC_BOOTSTRAP_ADMIN_USERNAME": "fixture-admin", "KC_BOOTSTRAP_ADMIN_PASSWORD": admin_pw,
            "KC_TRUSTSTORE_PATHS": str(good[0])}, stack, tls_failure=tls_failure)
        wait_for(lambda: loopback_listener_ready(keycloak_process, kc_port), "Keycloak listener unavailable")
        wait_for(lambda: loopback_listener_ready(keycloak_process, kc_port) and
                 request(key_origin, "/realms/customer/.well-known/openid-configuration")[0] == 200,
                 "Keycloak startup failed")
        app_env = {**env, "AUTH_URL": origin, "AUTH_SECRET": cookie_key,
                   "STOREFRONT_KEYCLOAK_ISSUER": issuer, "STOREFRONT_KEYCLOAK_CLIENT_SECRET": client_key,
                   "STOREFRONT_AUTH_DATABASE_URL": app_url, "STOREFRONT_AUTH_TOKEN_KEY": vault_key}
        pg.sql("SELECT 1", "storefront_auth")
        next_process = child(["node", storefront / "node_modules/next/dist/bin/next", "start",
                              "--hostname", HOST, "--port", str(next_port)], app_env, stack, storefront)
        wait_for(lambda: loopback_listener_ready(next_process, next_port), "storefront listener unavailable")
        serve(trusted, stack)
        serve(untrusted, stack)
        wait_for(lambda: loopback_listener_ready(next_process, next_port) and
                 request(origin, "/api/auth/csrf", ca=good[0])[0] == 200, "storefront startup failed")
        # Browser tests below use real TLS, not ignore_https_errors.
        with sync_playwright() as playwright:
            browser = playwright.chromium.launch(executable_path=str(args.chromium), env=env, headless=True,
                                                  args=["--disable-background-networking"])
            stack.callback(browser.close)
            browser_tests(browser, origin, bad_origin, key_origin, issuer, good[0], username,
                          user_pw, admin_pw, user_id, smtp, pg, storefront, app_env,
                          trusted, untrusted, tls_failure)
            stack.pop_all().close()


def browser_tests(browser, origin, bad_origin, key_origin, issuer, ca, username,
                  password, admin_password, user_id, smtp, pg, storefront, env,
                  trusted, untrusted, tls_failure):
    ctx = browser.new_context(ignore_https_errors=False)
    # Restrict browser requests to the two fixture origins (no external links).
    ctx.route("**/*", lambda route: route.continue_() if
              urllib.parse.urlsplit(route.request.url).scheme in ("http", "https") and
              route.request.url.startswith((origin + "/", key_origin + "/")) else route.abort())
    page = ctx.new_page()
    oidc = []
    bodies = []
    capture_errors = []

    def track(req):
        if req.url.startswith(issuer + "/protocol/openid-connect/auth?"):
            oidc.append(urllib.parse.parse_qs(urllib.parse.urlsplit(req.url).query))

    def capture(res):
        if res.url.startswith(origin + "/") and res.status == 200 and (
                res.url.endswith("/api/auth/session") or "/_next/static/" in res.url
                or res.request.resource_type == "document"):
            try:
                bodies.append((res.request.resource_type, res.body()))
            except Exception:
                capture_errors.append(res.request.resource_type)

    page.on("request", track)
    page.on("response", capture)

    def cookie():
        return next((c for c in ctx.cookies(origin) if c["name"] == COOKIE), None)

    def login():
        page.goto(origin + "/api/auth/signin", wait_until="domcontentloaded")
        page.locator("button[type=submit]").first.click()
        page.locator("#username").fill(username)
        page.locator("#password").fill(password)
        page.locator("#kc-login").click()

    def session(value):
        return request(origin, "/api/auth/session", headers={"Cookie": COOKIE + "=" + value}, ca=ca)

    def valid(value):
        status, _, body = session(value)
        require(status == 200 and set(json.loads(body)) == {"expires"}, "session not expiry-only")

    def denied(value):
        status, _, body = session(value)
        require(status == 200 and json.loads(body) is None, "old cookie accepted")

    def row_for(value):
        # Independent JWE claim and AES-GCM extraction; all transient input in memory.
        script = """
import {decode} from 'next-auth/jwt';
import {createHash,createDecipheriv} from 'node:crypto';
let s=''; for await(const c of process.stdin) s+=c; const i=JSON.parse(s);
if (i.cookie) {
 const p=await decode({token:i.cookie,salt:i.name,secret:process.env.AUTH_SECRET});
 if(!p || !/^[A-Za-z0-9_-]{43}$/.test(p.reference) ||
 Object.keys(p).some(k=>!['reference','iat','exp','jti'].includes(k))) process.exit(2);
 console.log(JSON.stringify({ref:p.reference,hash:createHash('sha256').update(p.reference).digest('hex')}));
} else {
 const b=Buffer.from(i.encrypted_tokens,'base64url');
 const d=createDecipheriv('aes-256-gcm',Buffer.from(process.env.STOREFRONT_AUTH_TOKEN_KEY,'base64url'),b.subarray(0,12));
 d.setAAD(Buffer.from(JSON.stringify(['storefront-auth-v1',i.reference_hash,i.generation,i.key_id])));
 d.setAuthTag(b.subarray(12,28));
 console.log(Buffer.concat([d.update(b.subarray(28)),d.final()]).toString('utf8'));
}
"""
        data = json.loads(run(["node", "--input-type=module", "-e", script], env, storefront,
                              json.dumps({"cookie": value, "name": COOKIE})))
        digest = data["hash"]
        require(re.fullmatch("[0-9a-f]{64}", digest), "invalid hash")
        raw = pg.sql("SELECT row_to_json(s)::text FROM auth_sessions s WHERE reference_hash='"
                     + digest + "'", "storefront_auth")
        require(bool(raw), "no matching session row")
        row = json.loads(raw)
        tokens = json.loads(run(["node", "--input-type=module", "-e", script], env, storefront, json.dumps(row)))
        require(set(tokens) == {"accessToken", "refreshToken", "idToken"}, "missing vault fields")
        return data["ref"], digest, row, tokens

    def fresh():
        ctx.clear_cookies()
        login()
        page.wait_for_url(origin + "/**", timeout=30000)
        require(cookie() is not None, "login did not issue cookie")
        valid(cookie()["value"])
        return cookie()["value"]

    def signout():
        page.goto(origin + "/", wait_until="domcontentloaded")
        navigations = []
        def observe(res):
            if res.request.is_navigation_request():
                navigations.append((res.url, res.status))
        page.on("response", observe)
        try:
            with page.expect_response(lambda res: res.url == origin + "/api/auth/signout"
                                      and res.request.method == "POST") as logout:
                page.evaluate("""async () => {
                  const {csrfToken}=await (await fetch('/api/auth/csrf')).json();
                  const form=document.createElement('form');form.method='POST';form.action='/api/auth/signout';
                  const field=document.createElement('input');field.name='csrfToken';field.value=csrfToken;
                  form.append(field);document.body.append(form);form.submit();
                }""")
            response = logout.value
            location = response.headers.get("location", "")
            require(response.status == 303 and location.startswith(issuer + "/protocol/openid-connect/logout?"),
                    "unexpected SSO logout destination")
            deadline = time.monotonic() + 30
            while time.monotonic() < deadline:
                if any(url == origin + "/" and status == 200 for url, status in navigations):
                    break
                if page.url.startswith(key_origin + "/"):
                    confirm = page.locator("#kc-logout")
                    if confirm.count() and confirm.is_visible():
                        confirm.click()
                page.wait_for_timeout(100)
            require(any(url.startswith(issuer + "/protocol/openid-connect/logout") for url, _ in navigations)
                    and any(url == origin + "/" and status == 200 for url, status in navigations),
                    "SSO logout browser chain incomplete")
        finally:
            page.remove_listener("response", observe)

    def admin(path, method="GET", obj=None):
        body = urllib.parse.urlencode({"grant_type": "password", "client_id": "admin-cli",
            "username": "fixture-admin", "password": admin_password})
        status, _, data = request(key_origin, "/realms/master/protocol/openid-connect/token", "POST",
                                  body, {"Content-Type": "application/x-www-form-urlencoded"})
        require(status == 200, "fixture admin login failed")
        return request(key_origin, "/admin/realms/customer/" + path, method,
                       json.dumps(obj) if obj is not None else None,
                       {"Authorization": "Bearer " + json.loads(data)["access_token"],
                        "Content-Type": "application/json"})

    login()
    wait_for(smtp.last_message, "verification mail not received", 40)
    require(cookie() is None, "unverified user obtained session")
    msg = email.message_from_bytes(smtp.last_message(), policy=email.policy.default)
    candidates = []
    from html import unescape
    for part in msg.walk():
        if part.get_content_type() in ("text/plain", "text/html"):
            candidates.extend(re.findall(r'http://localhost:[0-9]+/realms/customer/login-actions/action-token\?[^\s"<]+',
                                         unescape(part.get_content())))
    require(bool(candidates), "no local verification link")
    link = candidates[0].rstrip(".)")
    require(link.startswith(issuer + "/login-actions/action-token?"), "unexpected verification origin")
    page.goto(link)
    if page.url.startswith(key_origin) and page.locator("#kc-continue").count():
        page.locator("#kc-continue").click()
    if cookie() is None:
        fresh()
    first = cookie()
    require(first and first["secure"] and first["httpOnly"] and first["sameSite"] == "Lax"
            and first["path"] == "/", "cookie attributes missing")
    value = first["value"]
    require(any(all(p.get(k) for k in ("state", "nonce", "code_challenge")) and
                p.get("code_challenge_method") == ["S256"] for p in oidc), "OIDC protection missing")
    valid(value)
    ref, digest, row, tokens = row_for(value)
    require(row["generation"] == 0, "unexpected initial generation")
    page.goto(origin + "/", wait_until="networkidle")
    require(not capture_errors and any(kind == "document" and body for kind, body in bodies)
            and any(kind == "script" and body for kind, body in bodies), "incomplete browser non-disclosure artifacts")
    public = b"\n".join([body for _, body in bodies] + [session(value)[2], value.encode(), row["encrypted_tokens"].encode()])
    require(all(s.encode() not in public for s in [ref, *tokens.values()]), "reference/token leaked")
    print("PASS real SMTP verification, TLS browser, PKCE/state/nonce and encrypted ref-only cookie", flush=True)

    pg.sql("UPDATE auth_sessions SET access_expires_at=clock_timestamp()+interval '2 seconds' "
           "WHERE reference_hash='" + digest + "'", "storefront_auth")
    valid(value)
    _, _, refreshed, new_tokens = row_for(value)
    require(refreshed["generation"] == 1 and new_tokens["refreshToken"] != tokens["refreshToken"],
            "real refresh did not rotate generation/token")
    print("PASS real Keycloak refresh", flush=True)
    require(request(origin, "/api/auth/signout", "POST", "", {"Origin": "https://wrong.invalid"}, ca)[0] == 403,
            "cross-origin logout accepted")
    require(request(origin, "/api/auth/signin/keycloak?callbackUrl=bad", "POST", "",
                    {"Origin": origin}, ca)[0] == 403, "login override accepted")
    require(request(origin, "/api/auth/signout", ca=ca)[0] == 404, "GET signout accepted")
    signout()
    require(cookie() is None, "signout retained cookie")
    require(pg.sql("SELECT revoked_at IS NOT NULL FROM auth_sessions WHERE reference_hash='" + digest + "'",
                   "storefront_auth") == "t", "logout not persisted")
    denied(value)
    print("PASS origin refusal, DB revocation, cookie deletion, SSO return", flush=True)

    value = fresh()
    before = len(trusted.bcl)
    require(admin("users/" + user_id + "/logout", "POST")[0] == 204, "admin logout failed")
    wait_for(lambda: len(trusted.bcl) > before, "trusted BCL not delivered", 30)
    require(trusted.bcl[-1] == 200, "trusted BCL rejected")
    denied(value)
    print("PASS trusted-CA BCL and old-cookie rejection", flush=True)

    value = fresh()
    status, _, data = admin("clients?clientId=storefront")
    require(status == 200, "client lookup failed")
    client = json.loads(data)[0]
    client["attributes"]["backchannel.logout.url"] = bad_origin + "/api/auth/backchannel-logout"
    require(admin("clients/" + client["id"], "PUT", client)[0] == 204, "fixture update failed")
    tls_failure.clear()
    require(admin("users/" + user_id + "/logout", "POST")[0] == 204, "admin logout failed")
    wait_for(tls_failure.is_set, "no classified Keycloak TLS rejection observed", 30)
    require(not untrusted.bcl, "untrusted CA delivered BCL")
    valid(value)
    print("PASS untrusted BCL not delivered; admin 204 is not revocation evidence", flush=True)

    client["attributes"]["backchannel.logout.url"] = origin + "/api/auth/backchannel-logout"
    require(admin("clients/" + client["id"], "PUT", client)[0] == 204, "fixture update failed")
    value = fresh()
    pg.stop()
    status, headers, _ = session(value)
    require(status == 503 and not any(h.lower() == "set-cookie" for h in headers), "DB stop session not fail-closed")
    status, headers, _ = request(origin, "/api/auth/signout", "POST", "",
                                 {"Origin": origin, "Cookie": COOKIE + "=" + value}, ca)
    require(status == 503 and not any(h.lower() == "set-cookie" for h in headers),
            "DB stop logout not fail-closed")
    pg.start()
    require(session(value)[0] == 503, "restart reopened session before recovery")
    pg.file(storefront / "db/operations/close.sql", "storefront_auth")
    pg.file(storefront / "db/operations/recover.sql", "storefront_auth")
    denied(value)
    time.sleep(7)
    fresh()
    print("PASS actual DB stop/restart closed; operator recovery rejects old cookie and fresh login", flush=True)
    ctx.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--storefront", type=Path, required=True, help="disposable, built storefront checkout")
    parser.add_argument("--keycloak", type=Path, required=True, help="clean Keycloak 26.8.4 distribution")
    parser.add_argument("--pg-share", type=Path, required=True, help="PostgreSQL 17.12 share directory")
    parser.add_argument("--pg-lib", type=Path, required=True, help="PostgreSQL 17.12 private shared libraries")
    parser.add_argument("--chromium", type=Path, required=True, help="Chromium headless shell 156.0.8078.79")
    try:
        main(parser.parse_args())
    except FixtureFailure as exc:
        print("FAIL:", str(exc))
        raise SystemExit(1) from None
    except Exception as exc:
        # Browser/tool errors may carry secret test inputs. Do not print them.
        print("FAIL: fixture execution error (" + type(exc).__name__ + ")")
        raise SystemExit(1) from None
