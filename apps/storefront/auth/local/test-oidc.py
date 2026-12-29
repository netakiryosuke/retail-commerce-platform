"""Local-only Keycloak + BFF browser test. Requires Python Playwright and Chromium."""
import email
from email.policy import default
from html.parser import HTMLParser
import json
import os
import queue
import secrets
import socketserver
import subprocess
import threading
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright

KEYCLOAK = "http://127.0.0.1:8080"
BFF = "https://localhost:3443"
ISSUER = KEYCLOAK + "/realms/customer"
RECIPIENT = "customer-" + secrets.token_hex(6) + "@example.test"
PASSWORD = secrets.token_urlsafe(24)
INBOX = queue.Queue()


class SMTPHandler(socketserver.StreamRequestHandler):
    def handle(self):
        self.wfile.write(b"220 local test SMTP\r\n")
        data = None
        recipient = False
        for raw in self.rfile:
            if data is not None:
                if raw == b".\r\n":
                    INBOX.put(b"".join(data))
                    data = None
                    self.wfile.write(b"250 queued locally\r\n")
                else:
                    data.append(raw[1:] if raw.startswith(b"..") else raw)
                continue
            command = raw.decode("ascii", "replace").strip()
            upper = command.upper()
            if upper.startswith(("EHLO ", "HELO ")):
                self.wfile.write(b"250-localhost\r\n250 8BITMIME\r\n")
            elif upper.startswith("MAIL FROM:"):
                recipient = False
                self.wfile.write(b"250 ok\r\n")
            elif upper.startswith("RCPT TO:"):
                recipient = RECIPIENT.lower() in command.lower()
                self.wfile.write(b"250 ok\r\n" if recipient else b"550 not an allowed local recipient\r\n")
            elif upper == "DATA" and recipient:
                data = []
                self.wfile.write(b"354 send message\r\n")
            elif upper == "QUIT":
                self.wfile.write(b"221 bye\r\n")
                return
            else:
                self.wfile.write(b"250 ok\r\n")


class Links(HTMLParser):
    def __init__(self):
        super().__init__()
        self.urls = []

    def handle_starttag(self, tag, attrs):
        if tag == "a":
            href = dict(attrs).get("href")
            if href:
                self.urls.append(href)


def verification_url(raw):
    message = email.message_from_bytes(raw, policy=default)
    if RECIPIENT not in message["to"]:
        raise AssertionError("Unexpected SMTP recipient")
    parser = Links()
    for part in message.walk():
        if part.get_content_type() == "text/html":
            parser.feed(part.get_content())
    for url in parser.urls:
        parsed = urlparse(url)
        if ((parsed.scheme, parsed.hostname, parsed.port) == ("http", "127.0.0.1", 8080)
                and parsed.path.startswith("/realms/customer/login-actions/action-token")):
            return url
    raise AssertionError("No local email verification link")


def test():
    socketserver.ThreadingTCPServer.allow_reuse_address = True
    with socketserver.ThreadingTCPServer(("127.0.0.1", 1025), SMTPHandler) as smtp:
        thread = threading.Thread(target=smtp.serve_forever, daemon=True)
        thread.start()
        try:
            with sync_playwright() as playwright:
                admin = playwright.request.new_context()
                token_response = admin.post(KEYCLOAK + "/realms/master/protocol/openid-connect/token", form={
                    "grant_type": "password", "client_id": "admin-cli",
                    "username": os.environ["KC_BOOTSTRAP_ADMIN_USERNAME"],
                    "password": os.environ["KC_BOOTSTRAP_ADMIN_PASSWORD"],
                })
                if token_response.status != 200:
                    raise AssertionError("Local test administrator login failed")
                headers = {"Authorization": "Bearer " + token_response.json()["access_token"]}
                created = admin.post(KEYCLOAK + "/admin/realms/customer/users", headers=headers, data={
                    "username": RECIPIENT, "email": RECIPIENT,
                    "firstName": "Local", "lastName": "Test",
                    "enabled": True, "emailVerified": False,
                    "credentials": [{"type": "password", "value": PASSWORD, "temporary": False}],
                })
                if created.status != 201:
                    raise AssertionError("Local test user creation failed")
                browser = playwright.chromium.launch(executable_path=os.environ.get("CHROMIUM_PATH", "/usr/bin/chromium"),
                                                     args=["--no-sandbox", "--disable-gpu", "--no-zygote", "--single-process"])
                context = browser.new_context(ignore_https_errors=True)
                page = context.new_page()
                print("ブラウザ起動、ログイン画面へ")
                page.goto(BFF + "/api/auth/signin")
                page.locator("form[action='" + BFF + "/api/auth/signin/keycloak'] button").click()
                page.wait_for_url(ISSUER + "/**")
                parsed = urlparse(page.url)
                from urllib.parse import parse_qs
                query = parse_qs(parsed.query)
                assert query.get("code_challenge_method") == ["S256"]
                assert all(query.get(field) for field in ("state", "nonce", "code_challenge"))
                print("認可リクエストのPKCE/state/nonce確認")
                page.locator("#username").fill(RECIPIENT)
                page.locator("#password").fill(PASSWORD)
                page.locator("#kc-login").click()
                page.wait_for_url(ISSUER + "/**")
                session = context.request.get(BFF + "/api/auth/session").json()
                assert not session
                assert not any("session-token" in cookie["name"] for cookie in context.cookies(BFF))
                print("未確認メールのログインはセッション未発行")
                url = verification_url(INBOX.get(timeout=30))
                print("ローカルSMTP確認リンク受信")
                page.goto(url)
                # The default Keycloak email verification page may contain a
                # confirmation button, or continue directly into the OIDC callback.
                if page.url.startswith(ISSUER):
                    continue_link = page.get_by_role("link", name="Click here to proceed")
                    if continue_link.count():
                        continue_link.click()
                if not context.request.get(BFF + "/api/auth/session").json():
                    print("確認完了後に新しい認可リクエストでログイン")
                    page.goto(BFF + "/api/auth/signin")
                    page.locator("form[action='" + BFF + "/api/auth/signin/keycloak'] button").click()
                    page.locator("#username").fill(RECIPIENT)
                    page.locator("#password").fill(PASSWORD)
                    page.locator("#kc-login").click()
                page.wait_for_url(BFF + "/**", timeout=30_000)
                session_response = context.request.get(BFF + "/api/auth/session")
                session = session_response.json()
                if not isinstance(session, dict) or set(session) != {"expires"}:
                    print("ログイン戻り先のpath:", urlparse(page.url).path)
                    raise AssertionError("Session response not limited to expiry")
                if "no-store" not in session_response.headers.get("cache-control", ""):
                    raise AssertionError("Session response cache control missing")
                cookies = context.cookies(BFF)
                session_cookies = [cookie for cookie in cookies if "session-token" in cookie["name"]]
                if len(session_cookies) != 1:
                    raise AssertionError("Expected one reference session cookie")
                cookie = session_cookies[0]
                assert cookie["httpOnly"] and cookie["sameSite"] == "Lax"
                assert cookie["domain"] == "localhost" and cookie["secure"]
                page.goto(BFF + "/")
                scripts = set(page.locator("script[src]").evaluate_all("(els) => els.map(e => e.src)"))
                artifacts = [page.content(), session_response.text(), *(c["value"] for c in cookies)]
                for script in scripts:
                    if script.startswith(BFF + "/"):
                        artifacts.append(context.request.get(script).text())
                if not scripts:
                    raise AssertionError("Client bundle not inspected")
                for generation in (0, 1):
                    if generation:
                        refreshed = context.request.get(BFF + "/api/auth/session")
                        assert set(refreshed.json()) == {"expires"}
                        artifacts.append(refreshed.text())
                    check = subprocess.run(["node", "--conditions=react-server", "auth/local/check-browser-tokens.mjs"],
                        input=json.dumps({"sessionCookie": cookie, "artifacts": artifacts, "generation": generation}),
                        text=True, capture_output=True)
                    if check.returncode != 0:
                        raise AssertionError("Browser token boundary or generation check failed")
                    print(check.stdout.strip())
                print("実refresh後に世代が1へ更新")
                if os.environ.get("TEST_LOGOUT") == "local":
                    response = context.request.post(BFF + "/api/auth/signout", headers={"Origin": BFF}, max_redirects=0)
                    assert response.status == 303
                    assert not any("session-token" in c["name"] for c in context.cookies(BFF))
                    target = response.headers["location"]
                    assert target.startswith(ISSUER + "/protocol/openid-connect/logout?")
                    page.goto(target)
                    if page.url.startswith(ISSUER):
                        page.locator("#kc-logout").click()
                    page.wait_for_url(BFF + "/**")
                else:
                    user_id = created.headers["location"].split("/")[-1]
                    response = admin.post(KEYCLOAK + "/admin/realms/customer/users/" + user_id + "/logout", headers=headers)
                    assert response.status == 204
                context.add_cookies([cookie])
                replay = context.request.get(BFF + "/api/auth/session")
                assert replay.status == 200 and replay.json() is None
                print("ログアウト後に元のCookieを拒否")
                browser.close()
                admin.dispose()
        finally:
            smtp.shutdown()
            thread.join()


if __name__ == "__main__":
    try:
        test()
    except Exception as error:
        # Playwright exceptions may include authorization URLs, codes or cookies.
        print("ローカルOIDC試験失敗:", type(error).__name__)
        raise SystemExit(1) from None
