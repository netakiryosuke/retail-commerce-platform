"""Synthetic procfs listener/provenance tests; never starts a service."""
import ipaddress
import os
from pathlib import Path
import runpy
import signal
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
        return PROBE["procfs_listeners"](GROUP, self.proc, self.get_group, self.get_session)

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

    def test_cleanup_signals_owned_group_even_when_leader_exited(self):
        process = Mock(pid=GROUP)
        process.poll.return_value = 0
        process.wait.return_value = 0
        alive = True
        signals = []

        def killpg(group, signum):
            nonlocal alive
            self.assertEqual(group, GROUP)
            if not alive:
                raise ProcessLookupError()
            if signum == signal.SIGTERM:
                signals.append(signum)
                alive = False

        with patch.object(os, "killpg", side_effect=killpg):
            PROBE["stop_owned_group"](process)
        self.assertEqual(signals, [signal.SIGTERM])
        process.wait.assert_called_once()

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


if __name__ == "__main__":
    unittest.main()
