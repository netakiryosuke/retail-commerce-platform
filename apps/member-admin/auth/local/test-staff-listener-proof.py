"""Synthetic procfs listener/provenance tests; never starts a service."""
import ipaddress
import os
from pathlib import Path
import runpy
import signal
import ssl
import shutil
import subprocess
import tempfile
import types
import unittest
from unittest.mock import Mock, patch

PROBE = runpy.run_path(str(Path(__file__).with_name("test-keycloak-staff.py")))
HEADER = "sl local_address rem_address st tx_queue tr tm->when retrnsmt uid timeout inode\n"
GROUP = 101
PORT = 8080


def row(address, port, state, inode, family=4):
    # procfs native-endian words on the pinned Debian x86_64 environment.
    packed = ipaddress.ip_address(address).packed
    raw = b"".join(packed[index:index + 4][::-1] for index in range(0, len(packed), 4)).hex().upper()
    remote = "0" * (8 if family == 4 else 32)
    return f"0: {raw}:{port:04X} {remote}:0000 {state} 00000000:00000000 00:00000000 00000000 1000 0 {inode}\n"


class ListenerProofTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.proc = Path(self.temporary.name)
        self.group_for = {101: GROUP, 102: GROUP, 999: 999}
        (self.proc / "self/ns").mkdir(parents=True)
        (self.proc / "self/ns/net").symlink_to("net:[42]")
        for pid, inodes in ((101, (111, 222, 333, 444)), (102, (555,)), (999, (666,))):
            process = self.proc / str(pid)
            (process / "fd").mkdir(parents=True)
            (process / "ns").mkdir()
            (process / "ns/net").symlink_to("net:[42]")
            for index, inode in enumerate(inodes):
                (process / "fd" / str(index)).symlink_to(f"socket:[{inode}]")
        self.net = self.proc / "101/net"
        self.net.mkdir()
        self.tables = {
            "tcp": row("127.0.0.1", PORT, "0A", 111)
                   + row("192.0.2.2", 9000, "01", 222)
                   + row("0.0.0.0", 8001, "0A", 666),
            "tcp6": row("::1", 9001, "0A", 333, 6),
            "udp": row("127.0.0.1", 9002, "07", 444),
            "udp6": row("::1", 9003, "07", 555, 6),
        }
        self.write_tables()

    def write_tables(self):
        for name, data in self.tables.items():
            (self.net / name).write_text(HEADER + data, encoding="ascii")

    def get_group(self, pid):
        return self.group_for[pid]

    def get_session(self, pid):
        return self.group_for[pid]

    def listeners(self):
        return PROBE["procfs_listeners"](GROUP, self.proc, self.get_group, self.get_session, target_port=PORT)

    def test_only_owned_tcp_listen_and_udp_bound_sockets(self):
        owned = self.listeners()
        self.assertEqual(set(owned), {
            ("tcp", ipaddress.ip_address("127.0.0.1"), PORT),
            ("tcp", ipaddress.ip_address("::1"), 9001),
            ("udp", ipaddress.ip_address("127.0.0.1"), 9002),
            ("udp", ipaddress.ip_address("::1"), 9003),
        })
        PROBE["checked_listeners"](owned, PORT)

    def test_foreign_fd_directory_is_never_inspected(self):
        shutil.rmtree(self.proc / "999/fd")
        PROBE["checked_listeners"](self.listeners(), PORT)

    def test_ipv4_mapped_ipv6_loopback(self):
        self.tables["tcp6"] = row("::ffff:127.0.0.1", 9001, "0A", 333, 6)
        self.write_tables()
        PROBE["checked_listeners"](self.listeners(), PORT)

    def test_exact_mapped_http_target_and_ss_representation_equivalence(self):
        self.tables["tcp"] = ""
        self.tables["tcp6"] = row("::ffff:127.0.0.1", PORT, "0A", 111, 6)
        self.tables["udp"] = ""
        self.tables["udp6"] = ""
        self.write_tables()
        owned = self.listeners()
        PROBE["checked_listeners"](owned, PORT)
        expected = ("tcp", ipaddress.ip_address("127.0.0.1"), PORT)
        globals_ = PROBE["verify_loopback_listeners"].__globals__
        for mandatory, supplemental in ((owned, [expected]), ([expected], owned)):
            with patch.dict(globals_, {"procfs_listeners": Mock(return_value=mandatory),
                                        "ss_listeners": Mock(return_value=supplemental)}):
                self.assertEqual(PROBE["verify_loopback_listeners"](GROUP, PORT, {}, self.proc), "procfs+ss")

    def test_wrong_mapped_native_and_multiple_targets_fail_closed(self):
        for address, label in (("::ffff:192.0.2.2", "non-loopback"),
                               ("::ffff:127.0.0.2", "target-mismatch"),
                               ("127.0.0.2", "target-mismatch"),
                               ("::1", "target-mismatch")):
            with self.subTest(address=address):
                listener = ("tcp", ipaddress.ip_address(address), PORT)
                with self.assertRaisesRegex(PROBE["ListenerProofError"], "^" + label + "$"):
                    PROBE["checked_listeners"]([listener], PORT, allow_pending=True)
        self.tables["tcp"] = row("127.0.0.1", PORT, "0A", 111)
        for second in ("127.0.0.1", "::ffff:127.0.0.1", "::1"):
            with self.subTest(second=second):
                if ":" in second:
                    self.tables["tcp6"] = row(second, PORT, "0A", 333, 6)
                    self.tables["tcp"] = row("127.0.0.1", PORT, "0A", 111)
                else:
                    self.tables["tcp6"] = ""
                    self.tables["tcp"] = (row("127.0.0.1", PORT, "0A", 111)
                                          + row(second, PORT, "0A", 333))
                self.write_tables()
                with self.assertRaisesRegex(PROBE["ListenerProofError"], "^multiple-targets$"):
                    PROBE["checked_listeners"](self.listeners(), PORT)

    def test_rejects_owned_wildcard_or_nonloopback_listener(self):
        for table, value in (
            ("tcp", row("0.0.0.0", PORT, "0A", 111)),
            ("tcp6", row("::", 9001, "0A", 333, 6)),
            ("udp", row("192.0.2.2", 9002, "01", 444)),
        ):
            with self.subTest(table=table):
                original = self.tables[table]
                self.tables[table] = value
                self.write_tables()
                with self.assertRaises(RuntimeError):
                    PROBE["checked_listeners"](self.listeners(), PORT)
                self.tables[table] = original
                self.write_tables()

    def test_rejects_unowned_or_missing_http_target(self):
        self.tables["tcp"] = row("127.0.0.1", PORT, "0A", 666)
        self.write_tables()
        with self.assertRaises(RuntimeError):
            PROBE["checked_listeners"](self.listeners(), PORT)

    def test_rejects_different_network_namespace(self):
        (self.proc / "102/ns/net").unlink()
        (self.proc / "102/ns/net").symlink_to("net:[99]")
        with self.assertRaises(RuntimeError):
            self.listeners()

    def test_group_namespace_must_equal_probe_namespace(self):
        (self.proc / "self/ns/net").unlink()
        (self.proc / "self/ns/net").symlink_to("net:[99]")
        with self.assertRaises(RuntimeError):
            self.listeners()

    def test_no_listener_may_retry_but_foreign_or_wrong_listener_cannot(self):
        self.tables["tcp"] = ""
        self.write_tables()
        with self.assertRaises(PROBE["ListenerNotReady"]):
            PROBE["checked_listeners"](self.listeners(), PORT, allow_pending=True)
        self.tables["tcp"] = row("127.0.0.1", PORT, "0A", 666)
        self.write_tables()
        with self.assertRaises(RuntimeError) as conflict:
            self.listeners()
        self.assertNotIsInstance(conflict.exception, PROBE["ListenerNotReady"])
        self.tables["tcp"] = row("127.0.0.2", PORT, "0A", 111)
        self.write_tables()
        with self.assertRaises(RuntimeError) as wrong:
            PROBE["checked_listeners"](self.listeners(), PORT, allow_pending=True)
        self.assertNotIsInstance(wrong.exception, PROBE["ListenerNotReady"])

    def test_procfs_is_mandatory_even_when_ss_has_target(self):
        globals_ = PROBE["verify_loopback_listeners"].__globals__
        expected = ("tcp", ipaddress.ip_address("127.0.0.1"), PORT)
        wildcard = ("udp", ipaddress.ip_address("0.0.0.0"), 9000)
        ss = Mock(return_value=[expected])
        with patch.dict(globals_, {"procfs_listeners": Mock(return_value=[expected, wildcard]), "ss_listeners": ss}):
            with self.assertRaises(RuntimeError):
                PROBE["verify_loopback_listeners"](GROUP, PORT, {}, self.proc)
        ss.assert_not_called()
        with patch.dict(globals_, {"procfs_listeners": Mock(side_effect=PermissionError), "ss_listeners": ss}):
            with self.assertRaises(PermissionError):
                PROBE["verify_loopback_listeners"](GROUP, PORT, {}, self.proc)
        ss.assert_not_called()

    def test_missing_or_permission_denied_owned_fd_cannot_pass(self):
        real_readlink = os.readlink
        target = self.proc / "101/fd/0"
        for error in (FileNotFoundError, PermissionError):
            with self.subTest(error=error):
                def fail_owned_readlink(path, *args, **kwargs):
                    if Path(path) == target:
                        raise error()
                    return real_readlink(path, *args, **kwargs)

                with patch.object(os, "readlink", side_effect=fail_owned_readlink):
                    with self.assertRaises((RuntimeError, PermissionError)):
                        self.listeners()

    def test_missing_protocol_table_cannot_pass(self):
        (self.net / "udp6").unlink()
        with self.assertRaises(RuntimeError):
            self.listeners()

    def test_netlink_denial_even_exit_zero_requests_procfs_fallback(self):
        denied = types.SimpleNamespace(returncode=0, stdout="",
                                       stderr="Cannot open netlink socket: Operation not permitted\n")
        with patch.object(shutil, "which", return_value="/usr/bin/ss"), patch.object(subprocess, "run", return_value=denied):
            self.assertIsNone(PROBE["ss_listeners"](GROUP, {}, self.proc))

    def test_diagnostic_labels_are_fixed_and_do_not_include_input(self):
        with self.assertRaisesRegex(PROBE["ListenerProofError"], "^membership$"):
            PROBE["procfs_listeners"](GROUP, self.proc, self.get_group, lambda pid: 999, target_port=PORT)
        fd = self.proc / "101/fd/0"
        fd.unlink()
        fd.symlink_to("socket:[untrusted-content]")
        with self.assertRaisesRegex(PROBE["ListenerProofError"], "^fd-parse$"):
            self.listeners()
        fd.unlink()
        fd.symlink_to("socket:[111]")
        self.tables["tcp"] = "malformed-untrusted-content\n"
        self.write_tables()
        with self.assertRaisesRegex(PROBE["ListenerProofError"], "^native-table$"):
            self.listeners()
        self.tables["tcp"] = row("127.0.0.1", PORT, "0A", 666)
        self.write_tables()
        with self.assertRaisesRegex(PROBE["ListenerProofError"], "^foreign-target$"):
            self.listeners()
        with self.assertRaisesRegex(PROBE["ListenerProofError"], "^non-loopback$"):
            PROBE["checked_listeners"]([("tcp", ipaddress.ip_address("192.0.2.2"), PORT)], PORT)
        with self.assertRaisesRegex(PROBE["ListenerProofError"], "^target-mismatch$"):
            PROBE["checked_listeners"]([], PORT)

    def test_ss_mismatch_and_unstable_snapshot_have_fixed_labels(self):
        globals_ = PROBE["verify_loopback_listeners"].__globals__
        expected = ("tcp", ipaddress.ip_address("127.0.0.1"), PORT)
        extra = ("tcp", ipaddress.ip_address("127.0.0.1"), PORT + 1)
        with patch.dict(globals_, {"procfs_listeners": Mock(return_value=[expected]),
                                    "ss_listeners": Mock(return_value=[expected, extra])}):
            with self.assertRaisesRegex(PROBE["ListenerProofError"], "^ss-mismatch$"):
                PROBE["verify_loopback_listeners"](GROUP, PORT, {}, self.proc)
        globals_ = PROBE["procfs_listeners"].__globals__
        with patch.dict(globals_, {"socket_snapshot": Mock(side_effect=FileNotFoundError("untrusted-content"))}):
            with self.assertRaisesRegex(PROBE["ListenerProofError"], "^unstable-snapshot$"):
                self.listeners()

    def test_cleanup_signals_owned_group_even_when_leader_exited(self):
        process = Mock(pid=GROUP)
        identity = (GROUP, GROUP, GROUP, 123456)
        members = Mock(side_effect=[{GROUP, 102}, {GROUP}])
        running = Mock(return_value=False)
        signal_group = Mock()
        globals_ = PROBE["stop_owned_group"].__globals__

        with patch.dict(globals_, {"group_members": members, "process_running": running,
                                   "signal_owned_group": signal_group}):
            PROBE["stop_owned_group"](process, identity)
        signal_group.assert_called_once_with(identity, signal.SIGTERM)
        process.wait.assert_called_once()
        process.poll.assert_not_called()

    def test_reused_leader_identity_cannot_be_signaled(self):
        identity = (GROUP, GROUP, GROUP, 123456)
        changed = (GROUP, GROUP, GROUP, 999999)
        globals_ = PROBE["signal_owned_group"].__globals__
        with patch.dict(globals_, {"leader_status": Mock(return_value=(changed, "S"))}), patch.object(os, "killpg") as kill:
            with self.assertRaises(RuntimeError):
                PROBE["signal_owned_group"](identity, signal.SIGTERM)
        kill.assert_not_called()

    def test_readiness_check_keeps_leader_unreaped(self):
        identity = (GROUP, GROUP, GROUP, 123456)
        globals_ = PROBE["process_running"].__globals__
        with patch.dict(globals_, {"verify_leader": Mock()}), patch.object(os, "waitid", return_value=None) as wait_id:
            self.assertTrue(PROBE["process_running"](identity))
        wait_id.assert_called_once_with(os.P_PID, GROUP, os.WEXITED | os.WNOHANG | os.WNOWAIT)

    def test_unsafe_ancestor_and_retained_workspace(self):
        unsafe = self.proc / "unsafe"
        unsafe.mkdir(mode=0o700)
        child = unsafe / "child"
        child.mkdir(mode=0o700)
        unsafe.chmod(0o770)
        with self.assertRaises(RuntimeError):
            PROBE["private_directory"](str(child))
        unsafe.chmod(0o700)
        workspace = PROBE["ProbeWorkspace"](child)
        with workspace:
            workspace.retain = True
        self.assertTrue(workspace.path.is_dir())
        shutil.rmtree(workspace.path)


class EnrollmentDiagnosticTest(unittest.TestCase):
    @staticmethod
    def page(html, status=200):
        return status, "http://127.0.0.1/realms/staff/login-actions/test", html.encode("ascii")

    def test_only_https_loopback_issuer_with_exact_staff_path(self):
        origin = PROBE["keycloak_https_origin"]
        self.assertEqual(origin("https://127.0.0.1:8443/realms/staff"), ("https", "127.0.0.1", 8443))
        for url in ("http://127.0.0.1:8443/realms/staff", "https://127.0.0.1/realms/staff",
                    "https://localhost:8443/realms/staff", "https://127.0.0.2:8443/realms/staff",
                    "https://127.0.0.1:8443/realms/master", "https://127.0.0.1:8443/realms/staff?secret=x"):
            with self.subTest(url=url):
                with self.assertRaises(RuntimeError):
                    origin(url)

    def test_fresh_issuer_certificate_command_requests_ip_san_and_private_key(self):
        with tempfile.TemporaryDirectory() as folder:
            work = Path(folder)
            def generate(command, **kwargs):
                Path(command[command.index("-out") + 1]).write_text("test-certificate")
                key = Path(command[command.index("-keyout") + 1])
                key.write_text("test-key")
                key.chmod(0o600)
            with patch.dict(PROBE["certificate_files"].__globals__, {"system_program": Mock(return_value="/usr/bin/openssl")}), patch.object(
                    subprocess, "run", side_effect=generate) as execute:
                cert, key = PROBE["certificate_files"](work, {}, "keycloak", "127.0.0.1", "IP:127.0.0.1")
            command = execute.call_args.args[0]
            self.assertIn("subjectAltName=IP:127.0.0.1", command)
            self.assertIn("extendedKeyUsage=serverAuth", command)
            self.assertEqual(cert.name, "keycloak.crt")
            self.assertEqual(key.name, "keycloak.key")
            self.assertTrue(execute.call_args.kwargs["capture_output"])

    def test_tls_trust_only_loads_explicit_certificates_and_verifies_names(self):
        context = Mock(check_hostname=True, verify_mode=ssl.CERT_REQUIRED)
        with patch.object(ssl, "SSLContext", return_value=context) as factory:
            self.assertIs(PROBE["pinned_tls_context"](Path("issuer.crt"), Path("callback.crt")), context)
        factory.assert_called_once_with(ssl.PROTOCOL_TLS_CLIENT)
        self.assertEqual(context.load_verify_locations.call_count, 2)
        context.load_verify_locations.assert_any_call(cafile="issuer.crt")
        context.load_verify_locations.assert_any_call(cafile="callback.crt")
        context.load_default_certs.assert_not_called()
        context.check_hostname = False
        with patch.object(ssl, "SSLContext", return_value=context):
            with self.assertRaises(RuntimeError):
                PROBE["pinned_tls_context"](Path("issuer.crt"))

    def test_unrelated_form_without_action_does_not_hide_login_form(self):
        forms = PROBE["Forms"]('<form id="unrelated"></form><form id="kc-form-login" action="/test"></form>').forms
        self.assertIsNone(forms["unrelated"][0])
        self.assertEqual(forms["kc-form-login"][0], "/test")

    def test_enrollment_http_diagnostic_is_allowlisted_and_redacted(self):
        diagnostic = PROBE["enrollment_response_diagnostic"]
        html = ('<div id="kc-error-message"><p class="instruction">'
                'Cannot login, credential setup required.</p>'
                '<p id="traceId" class="instruction">SECRET-ID</p></div>')
        page = (400, "https://example.test/?secret=SECRET-URL", html.encode())
        self.assertEqual(diagnostic(page), "HTTP-400 html-credential-setup-required")
        self.assertEqual(diagnostic((499, page[1], b"SECRET-CONTENT")), "HTTP-4xx html-unclassified")
        self.assertEqual(diagnostic((999, page[1], b"SECRET-CONTENT")), "HTTP-unknown html-unclassified")
        self.assertEqual(diagnostic(self.page(
            '<div id="kc-error-message"><p class="instruction">'
            'Authentication requirements not fulfilled</p></div>', 400)),
            "HTTP-400 html-acr-not-fulfilled")
        self.assertEqual(diagnostic(self.page("Authentication requirements not fulfilled", 400)),
                         "HTTP-400 html-unclassified")
        self.assertEqual(diagnostic(self.page(
            '<span class="pf-v5-c-alert__title kc-feedback-text">'
            'The requested level of authentication has not been satisfied.</span>', 400)),
            "HTTP-400 html-acr-not-fulfilled")
        self.assertEqual(diagnostic(self.page(
            '<div id="kc-error-message"><p class="instruction">'
            'Unexpected error when handling authentication request to identity provider.</p></div>', 400)),
            "HTTP-400 html-authentication-processing-error")

    def test_configure_totp_provider_exact_identity_and_enabled(self):
        status = PROBE["configure_totp_status"]
        row = {"alias": "CONFIGURE_TOTP", "providerId": "CONFIGURE_TOTP", "enabled": True}
        self.assertEqual(status([row]), "enabled")
        self.assertEqual(status([{**row, "enabled": False}]), "disabled")
        self.assertEqual(status([]), "missing")
        self.assertEqual(status([row, row]), "invalid-response")
        self.assertEqual(status([{**row, "providerId": "untrusted-SECRET"}]), "invalid-response")
        self.assertEqual(status([{**row, "enabled": "true"}]), "invalid-response")
        self.assertEqual(status({"SECRET": True}), "invalid-response")

    def test_enrollment_missing_form_or_seed_reports_only_fixed_phase(self):
        login = self.page('<form id="kc-form-login" action="/test"></form>')
        totp = self.page('<form id="kc-totp-settings-form" action="/test"></form>')
        for initial, following, label in (
            (self.page("<form id='other'></form>"), totp, "enrollment-login-form"),
            (self.page("<form id='kc-form-login'></form>"), totp, "enrollment-login-action"),
            (login, self.page("<form id='other'></form>"), "enrollment-totp-form"),
            (login, self.page("<form id='kc-totp-settings-form'></form>"), "enrollment-totp-action"),
            (login, totp, "enrollment-totp-seed"),
            (login, self.page("synthetic-untrusted-content", 500),
             "enrollment-totp-response HTTP-500 html-unclassified"),
        ):
            with self.subTest(label=label):
                probe = Mock()
                probe.start.return_value = (None, None, None, None, initial)
                probe.forms.side_effect = PROBE["Probe"].forms
                probe.submit.return_value = following
                with self.assertRaisesRegex(PROBE["EnrollmentError"], "^" + label + "$"):
                    PROBE["Probe"].enroll(probe, "synthetic-user", "synthetic-password", "client", "synthetic-secret")
                probe.exchange.assert_not_called()


if __name__ == "__main__":
    unittest.main()
