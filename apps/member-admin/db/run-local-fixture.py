#!/usr/bin/env python3
"""Run only against an already-started, owned, fresh loopback PostgreSQL fixture."""
import argparse
import os
from pathlib import Path
import re
import secrets
import stat
import subprocess
import urllib.parse


def require(condition):
    if not condition:
        raise RuntimeError("Fixture ownership proof failed")


def private_directory(path):
    require(path == path.resolve() and path.is_dir())
    mode = path.stat()
    require(mode.st_uid == os.geteuid() and stat.S_IMODE(mode.st_mode) & 0o077 == 0)


def process_proof(data, pg_bin):
    private_directory(data)
    private_directory(data.parent)
    pidfile = data / "postmaster.pid"
    require(pidfile.is_file() and not pidfile.is_symlink() and pidfile.stat().st_uid == os.geteuid()
            and stat.S_IMODE(pidfile.stat().st_mode) & 0o077 == 0)
    lines = pidfile.read_text(encoding="ascii").splitlines()
    require(len(lines) >= 8 and lines[1] == str(data) and lines[4] == ""
            and lines[5] == "127.0.0.1" and lines[7].strip() == "ready")
    pid, started, port = int(lines[0]), int(lines[2]), int(lines[3])
    require(pid > 1 and started > 0 and 1 <= port <= 65535)
    proc = Path("/proc") / str(pid)
    require(proc.stat().st_uid == os.geteuid()
            and (proc / "exe").resolve() == (pg_bin / "postgres").resolve())
    argv = (proc / "cmdline").read_bytes().decode("utf-8").split("\0")[:-1]
    require(argv and Path(argv[0]).resolve() == (pg_bin / "postgres").resolve())
    for flag, expected in (("-D", str(data)), ("-h", "127.0.0.1"), ("-p", str(port)), ("-k", "")):
        require(argv.count(flag) == 1 and argv[argv.index(flag) + 1] == expected)
    fields = (proc / "stat").read_text(encoding="ascii").rsplit(")", 1)[1].split()
    require(len(fields) > 19 and fields[0] not in ("Z", "X"))
    start_ticks = int(fields[19])
    require(os.readlink(proc / "ns/net") == os.readlink("/proc/self/ns/net"))
    sockets = set()
    for fd in (proc / "fd").iterdir():
        try:
            target = os.readlink(fd)
        except FileNotFoundError:
            continue
        match = re.fullmatch(r"socket:\[([0-9]+)\]", target)
        if match:
            sockets.add(match.group(1))
    listeners = []
    for name in ("tcp", "tcp6"):
        for line in (proc / "net" / name).read_text(encoding="ascii").splitlines()[1:]:
            fields = line.split()
            require(len(fields) >= 10)
            if fields[3] != "0A":
                continue
            addr, raw_port = fields[1].split(":")
            current_port = int(raw_port, 16)
            owned = fields[9] in sockets
            if current_port == port or owned:
                require(owned and name == "tcp" and addr.upper() == "0100007F" and current_port == port)
                listeners.append(fields[9])
    require(len(listeners) == 1)
    require((proc / "stat").read_text(encoding="ascii").rsplit(")", 1)[1].split()[19] == str(start_ticks))
    return pid, start_ticks, started, port


def checked(command, environment, cwd, timeout):
    result = subprocess.run(command, env=environment, cwd=cwd, capture_output=True, text=True, timeout=timeout)
    require(result.returncode == 0)
    return result.stdout


def require_test_counts(result):
    counts = {}
    for line in result.splitlines():
        match = re.fullmatch(r"(?:#|ℹ) (tests|pass|fail|skipped) ([0-9]+)", line)
        if match:
            require(match.group(1) not in counts)
            counts[match.group(1)] = int(match.group(2))
    require(counts.get("tests", 0) > 0 and counts.get("pass") == counts["tests"]
            and counts.get("fail") == 0 and counts.get("skipped") == 0)
    return counts


def run():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data-directory", type=Path, required=True)
    parser.add_argument("--pg-bin", type=Path, required=True)
    parser.add_argument("--pg-lib", type=Path, required=True)
    parser.add_argument("--node-bin", type=Path, required=True)
    args = parser.parse_args()
    data, pg_bin, pg_lib, node = (value.absolute() for value in
                                   (args.data_directory, args.pg_bin, args.pg_lib, args.node_bin))
    owner_password = os.environ.get("MEMBER_ADMIN_AUTH_TEST_ADMIN_PASSWORD")
    require(bool(owner_password) and not "\0" in owner_password)
    require(data == data.resolve() and pg_bin == pg_bin.resolve() and pg_lib == pg_lib.resolve()
            and node.is_file())
    private_directory(data.parent)
    env = {"PATH": str(node.parent) + ":/usr/bin:/bin", "HOME": str(data.parent),
           "TMPDIR": str(data.parent), "LANG": "C", "LC_ALL": "C", "TZ": "UTC"}
    pg_env = {**env, "LD_LIBRARY_PATH": str(pg_lib)}
    stage = "version and process ownership"
    try:
        for name in ("postgres", "pg_controldata", "psql"):
            version = checked([str(pg_bin / name), "--version"], pg_env, data.parent, 10)
            require(re.search(r"\b17\.12\b", version))
        require(checked([str(node), "--version"], env, data.parent, 10).strip() == "v26.15.1")
        identity = process_proof(data, pg_bin)
        _, _, started, port = identity
        control = checked([str(pg_bin / "pg_controldata"), str(data)], pg_env, data.parent, 10)
        matches = re.findall(r"^Database system identifier:\s*([0-9]+)\s*$", control, re.MULTILINE)
        require(len(matches) == 1)
        require(process_proof(data, pg_bin) == identity)
        marker, app_password = secrets.token_hex(32), secrets.token_urlsafe(32)
        proof = {"MEMBER_ADMIN_AUTH_TEST_SYSTEM_ID": matches[0],
                 "MEMBER_ADMIN_AUTH_TEST_DATA_DIRECTORY": str(data),
                 "MEMBER_ADMIN_AUTH_TEST_PORT": str(port),
                 "MEMBER_ADMIN_AUTH_TEST_STARTED_AT": str(started),
                 "MEMBER_ADMIN_AUTH_TEST_MARKER": marker}
        app = Path(__file__).resolve().parents[1]
        stage = "guarded fixture initialization"
        checked([str(pg_bin / "psql"), "-X", "-w", "-h", "127.0.0.1", "-p", str(port),
                 "-U", "member_admin_auth_owner", "-d", "postgres", "-f", str(app / "db/init-local.sql")],
                {**pg_env, **proof, "PGPASSWORD": owner_password, "PGCONNECT_TIMEOUT": "3",
                 "PGSSLMODE": "disable", "MEMBER_ADMIN_AUTH_TEST_APP_PASSWORD": app_password},
                data.parent, 90)
        require(process_proof(data, pg_bin) == identity)
        stage = "guarded staff PostgreSQL integration tests"
        def db_url(user, password):
            return f"postgres://{user}:{urllib.parse.quote(password, safe='')}@127.0.0.1:{port}/member_admin_auth"
        result = checked([str(node), "--conditions=react-server", "--test", "--test-isolation=none",
                          "test/staff-session-store.postgres.ts"],
                         {**env, **proof, "MEMBER_ADMIN_AUTH_TEST_ISOLATED": "true",
                          "MEMBER_ADMIN_AUTH_TEST_DATABASE_URL": db_url("member_admin_auth_app", app_password),
                          "MEMBER_ADMIN_AUTH_TEST_ADMIN_DATABASE_URL": db_url("member_admin_auth_owner", owner_password)},
                         app, 150)
        require(process_proof(data, pg_bin) == identity)
        counts = require_test_counts(result)
        for name in ("tests", "pass", "fail", "skipped"):
            print(f"{name} {counts[name]}")
        print("Owned staff PostgreSQL fixture tests completed", flush=True)
    except Exception:
        print("Staff PostgreSQL fixture failed at stage:", stage, flush=True)
        raise SystemExit(1) from None


if __name__ == "__main__":
    try:
        run()
    except Exception:
        print("Staff PostgreSQL fixture ownership or configuration rejected", flush=True)
        raise SystemExit(1) from None
