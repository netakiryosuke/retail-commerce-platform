"""Manual, disposable #53 RawCursor/TLS proof. Never connect to a pre-existing server."""
import hashlib
import os
from pathlib import Path
import secrets
import shutil
import socket
import stat
import subprocess
import sys
import tempfile
import time
import zipfile

HERE = Path(__file__).resolve().parent
SOURCE = HERE.parents[3]
WRITER_CODE = SOURCE / "replica-heartbeat-writer"
ADMIN = "fixture_admin"
WRITER = "heartbeat_fixture_writer"
DB = "product_master"
TABLE = "product_master.replication_heartbeats"
WHEELS = {
    "psycopg-3.3.11-py3-none-any.whl": "df7bcaeacddfe33dd05bf8d83b1ea575af3a1f79346f6a675f5f78d32eccc94e",
    "typing_extensions-4.15.0-py3-none-any.whl": "f0fa19c6845758ab08074a0cfa8b7aecb71c999ca73d62883bc25cc018c4e548",
}
MAX = 9223372036854775807


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def checked_path(raw, directory=False):
    path = Path(raw)
    require(path.is_absolute() and path.resolve(strict=True) == path, "Input path is not canonical")
    require(path.is_dir() if directory else path.is_file(), "Input kind mismatch")
    require(path.stat().st_uid == os.getuid() and not path.stat().st_mode & 0o022,
            "Input must be owned by the caller and not shared-writable")
    return path


def check_parent(raw):
    parent = checked_path(raw, True)
    require(stat.S_IMODE(parent.stat().st_mode) == 0o700, "Private work parent required")
    for ancestor in parent.parents:
        info = ancestor.stat()
        require(info.st_uid in (0, os.getuid()) and
                (not info.st_mode & 0o022 or
                 (ancestor == Path("/tmp") and info.st_uid == 0 and info.st_mode & stat.S_ISVTX)),
                "Unsafe work ancestor")
    return parent


def new_port():
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
    require(port != 5432, "Refuse default postgres port")
    return port


def unpack_wheel(path, target):
    expected = WHEELS.get(path.name)
    require(expected is not None and hashlib.sha256(path.read_bytes()).hexdigest() == expected,
            "Pinned wheel digest mismatch")
    with zipfile.ZipFile(path) as wheel:
        for item in wheel.infolist():
            relative = Path(item.filename)
            require(not relative.is_absolute() and ".." not in relative.parts and
                    not stat.S_ISLNK(item.external_attr >> 16), "Unsafe wheel member")
        wheel.extractall(target)


class Fixture:
    def __init__(self, root, pg_bin, pg_lib, pg_share):
        self.root = root
        self.bin = pg_bin
        self.lib = pg_lib
        self.share = pg_share
        self.port = new_port()
        self.data = root / "data"
        self.admin_secret = secrets.token_hex(24)
        self.writer_secret = secrets.token_hex(24)
        self.marker = secrets.token_hex(32)
        self.process = None
        self.process_start = None
        self.env = {"PATH": "/usr/bin:/bin", "LC_ALL": "C.UTF-8",
                    "LD_LIBRARY_PATH": str(pg_lib), "HOME": str(root), "TMPDIR": str(root)}
        self.ca = root / "ca.crt"
        self.wrong_ca = root / "other.crt"
        self.cert = root / "server.crt"
        self.key = root / "server.key"

    def run(self, program, *args):
        result = subprocess.run([str(program), *map(str, args)], env=self.env, cwd=self.root,
                                stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                stderr=subprocess.DEVNULL, timeout=60, check=False, text=True)
        require(result.returncode == 0, "Fixture command failed")
        return result.stdout

    def tls(self):
        openssl = Path("/usr/bin/openssl")
        for name, cert in (("ca", self.ca), ("other", self.wrong_ca)):
            self.run(openssl, "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                     "-subj", "/CN=fixture-" + name, "-keyout", self.root / (name + ".key"),
                     "-out", cert, "-addext", "basicConstraints=critical,CA:TRUE")
        self.run(openssl, "req", "-new", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=fixture",
                 "-keyout", self.key, "-out", self.root / "server.csr")
        extension = self.root / "server.ext"
        extension.write_text("subjectAltName=IP:127.0.0.1\nextendedKeyUsage=serverAuth\n")
        self.run(openssl, "x509", "-req", "-days", "1", "-in", self.root / "server.csr",
                 "-CA", self.ca, "-CAkey", self.root / "ca.key", "-CAcreateserial",
                 "-extfile", extension, "-out", self.cert)
        self.key.chmod(0o600)

    def start(self):
        version = self.run(self.bin / "postgres", "--version").split()
        require(version[:3] == ["postgres", "(PostgreSQL)", "17.12"], "Pinned PostgreSQL version required")
        self.tls()
        password_file = self.root / "admin-password"
        password_file.write_text(self.admin_secret + "\n")
        password_file.chmod(0o600)
        try:
            self.run(self.bin / "initdb", "-L", self.share, "-D", self.data,
                     "--auth-host=scram-sha-256", "--auth-local=scram-sha-256",
                     "--username", ADMIN, "--pwfile", password_file, "--no-locale", "-E", "UTF8")
        finally:
            password_file.unlink(missing_ok=True)
        (self.data / "pg_hba.conf").write_text(
            "local all all reject\n"
            f"hostssl postgres,{DB} {ADMIN} 127.0.0.1/32 scram-sha-256\n"
            f"hostssl {DB} {WRITER} 127.0.0.1/32 scram-sha-256\n"
            "host all all 0.0.0.0/0 reject\nhost all all ::/0 reject\n")
        args = [str(self.bin / "postgres"), "-D", str(self.data), "-h", "127.0.0.1",
                "-p", str(self.port), "-k", "", "-c", "ssl=on",
                "-c", f"ssl_cert_file={self.cert}", "-c", f"ssl_key_file={self.key}",
                "-c", "password_encryption=scram-sha-256", "-c", "log_statement=none",
                "-c", "log_min_error_statement=panic", "-c", "log_error_verbosity=terse"]
        self.process = subprocess.Popen(args, env=self.env, cwd=self.root, stdin=subprocess.DEVNULL,
                                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.process_start = self.identity()
        deadline = time.monotonic() + 45
        while time.monotonic() < deadline:
            require(self.process.poll() is None, "Own postgres exited before readiness")
            if (self.data / "postmaster.pid").is_file():
                try:
                    fields = (self.data / "postmaster.pid").read_text().splitlines()
                    if len(fields) < 6:
                        time.sleep(0.2)
                        continue
                    self.check_process()
                    with self.connect("postgres", ADMIN, self.admin_secret, autocommit=True) as connection:
                        self.guard(connection, "postgres")
                    return
                except psycopg.OperationalError:
                    pass
                except IndexError:
                    pass
            time.sleep(0.2)
        raise RuntimeError("Fixture readiness timed out")

    def identity(self):
        proc = Path("/proc") / str(self.process.pid)
        # proc stat fields after the final ')' begin at field 3; field 22 is starttime.
        start = (proc / "stat").read_text().rsplit(")", 1)[1].split()[19]
        return start

    def check_process(self):
        require(self.process.poll() is None and self.identity() == self.process_start,
                "Postgres process ownership lost")
        proc = Path("/proc") / str(self.process.pid)
        require((proc / "exe").resolve(strict=True) == (self.bin / "postgres").resolve(strict=True),
                "Postgres executable ownership mismatch")
        fields = (self.data / "postmaster.pid").read_text().splitlines()
        require(len(fields) >= 6 and int(fields[0]) == self.process.pid and
                fields[1] == str(self.data) and int(fields[3]) == self.port and not fields[4] and
                fields[5] == "127.0.0.1", "Postmaster identity/listener mismatch")

    def connect(self, db, user, password, *, autocommit=False, **overrides):
        require(db in ("postgres", DB) and user in (ADMIN, WRITER), "Unexpected synthetic client")
        parameters = {"host": "127.0.0.1", "hostaddr": "127.0.0.1", "port": self.port,
                      "dbname": db, "user": user, "password": password, "connect_timeout": 3,
                      "options": "-c statement_timeout=5000 -c lock_timeout=1000",
                      "sslmode": "verify-full", "sslrootcert": str(self.ca), "channel_binding": "require",
                      "gssencmode": "disable", "sslcertmode": "disable",
                      "sslcert": str(self.root / "unused-client.crt"), "sslkey": str(self.root / "unused-client.key"),
                      "sslcrl": str(self.root / "unused-root.crl"), "passfile": str(self.root / "unused.pgpass"),
                      "autocommit": autocommit,
                      "cursor_factory": psycopg.RawCursor if user == WRITER else psycopg.Cursor}
        require(set(overrides) <= {"host", "sslmode", "sslrootcert", "channel_binding"},
                "Unexpected connection override")
        require(overrides.get("host", "127.0.0.1") in ("127.0.0.1", "localhost"),
                "Non-loopback hostname forbidden")
        parameters.update(overrides)
        return psycopg.connect(**parameters)

    def guard(self, connection, db):
        self.check_process()
        actual = connection.execute(
            "SELECT current_database(), session_user, current_user, host(inet_server_addr()), "
            "inet_server_port(), current_setting('data_directory'), current_setting('listen_addresses'), "
            "current_setting('unix_socket_directories'), ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid()").fetchone()
        require(actual == (db, ADMIN, ADMIN, "127.0.0.1", self.port, str(self.data),
                           "127.0.0.1", "", True), "Same-connection administrator identity mismatch")

    def prepare(self):
        with self.connect("postgres", ADMIN, self.admin_secret, autocommit=True) as connection:
            self.guard(connection, "postgres")
            connection.execute("CREATE DATABASE product_master")
            connection.execute(psycopg.sql.SQL("CREATE ROLE heartbeat_fixture_writer LOGIN NOSUPERUSER "
                               "NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD {}")
                               .format(psycopg.sql.Literal(self.writer_secret)))
            connection.execute("REVOKE ALL ON DATABASE product_master FROM PUBLIC")
            connection.execute("GRANT CONNECT ON DATABASE product_master TO heartbeat_fixture_writer")
            connection.execute(psycopg.sql.SQL("ALTER DATABASE product_master SET fixture.marker TO {}")
                               .format(psycopg.sql.Literal(self.marker)))
        with self.connect(DB, ADMIN, self.admin_secret) as connection:
            self.guard(connection, DB)
            connection.execute("CREATE SCHEMA product_master")
            connection.execute("REVOKE ALL ON SCHEMA public FROM PUBLIC")
            # Only the exact heartbeat table contract and synthetic private-table sentinel are necessary here.
            connection.execute("CREATE TABLE product_master.replication_heartbeats "
                               "(stream VARCHAR(64) PRIMARY KEY, watermark BIGINT NOT NULL, published_at TIMESTAMPTZ NOT NULL)")
            connection.execute("CREATE TABLE product_master.sku_costs (sentinel INT)")
            connection.execute("INSERT INTO product_master.sku_costs VALUES (1)")
            connection.execute("GRANT USAGE ON SCHEMA product_master TO heartbeat_fixture_writer")
            connection.execute("GRANT SELECT (stream,watermark,published_at), UPDATE (watermark,published_at) "
                               "ON product_master.replication_heartbeats TO heartbeat_fixture_writer")
            connection.execute("INSERT INTO product_master.replication_heartbeats VALUES "
                               "(%s,1,statement_timestamp()-interval '1 minute')", (heartbeat_writer.STREAM,))

    def open_writer(self):
        self.check_process()
        connection = self.connect(DB, WRITER, self.writer_secret)
        try:
            actual = connection.execute(
                "SELECT current_database(), session_user, current_user, host(inet_server_addr()), "
                "inet_server_port(), current_setting('fixture.marker',true), "
                "ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid()").fetchone()
            require(actual == (DB, WRITER, WRITER, "127.0.0.1", self.port, self.marker, True),
                    "Writer identity mismatch")
            require(connection.execute(
                "SELECT NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls) "
                "FROM pg_roles WHERE rolname=current_user").fetchone() == (True,), "Writer privilege mismatch")
            return connection
        except BaseException:
            connection.close()
            raise

    def observe(self):
        with self.connect(DB, ADMIN, self.admin_secret) as connection:
            self.guard(connection, DB)
            return connection.execute("SELECT watermark,published_at FROM product_master.replication_heartbeats").fetchone()

    def verify(self):
        def transaction_factory():
            return heartbeat_transaction.transaction(self.open_writer)

        before = self.observe()
        heartbeat_writer.advance(transaction_factory)
        after = self.observe()
        require(after[0] == before[0] + 1 and after[1] >= before[1], "Committed tick mismatch")
        with transaction_factory() as tx:
            require(tx.execute(heartbeat_writer.ADVANCE_SQL, (heartbeat_writer.STREAM,)) == 1,
                    "Uncommitted tick failed")
        require(self.observe() == after, "Uncommitted update did not rollback")
        with self.connect(DB, ADMIN, self.admin_secret) as connection:
            self.guard(connection, DB)
            connection.execute("UPDATE product_master.replication_heartbeats SET watermark=%s", (MAX,))
        overflow = self.observe()
        try:
            heartbeat_writer.advance(transaction_factory)
        except heartbeat_writer.HeartbeatRejected:
            pass
        else:
            raise RuntimeError("Overflow update unexpectedly accepted")
        require(self.observe() == overflow, "Overflow modified row")
        print("RawCursor/transaction commit, rollback and overflow: PASS", flush=True)

        for db, password, options in (
            (DB, self.writer_secret, {"sslrootcert": str(self.wrong_ca)}),
            (DB, self.writer_secret, {"host": "localhost"}),
            (DB, self.writer_secret, {"sslmode": "disable", "channel_binding": "disable"}),
            ("postgres", self.writer_secret, {}),
            (DB, secrets.token_hex(24), {}),
        ):
            self.check_process()
            try:
                connection = self.connect(db, WRITER, password, **options)
            except psycopg.OperationalError:
                pass
            else:
                connection.close()
                raise RuntimeError("Negative connection unexpectedly accepted")
            with self.open_writer() as connection:
                require(connection.execute("SELECT 1").fetchone() == (1,), "Positive control failed")
        print("TLS/SCRAM/channel binding positive; CA, SAN, plaintext, DB, password negatives: PASS", flush=True)

        for query in (
            "SELECT * FROM product_master.sku_costs",
            "INSERT INTO product_master.replication_heartbeats VALUES ('fixture-other',1,now())",
            "DELETE FROM product_master.replication_heartbeats",
            "UPDATE product_master.replication_heartbeats SET stream='fixture-other'",
        ):
            with self.open_writer() as connection:
                try:
                    connection.execute(query)
                except psycopg.errors.InsufficientPrivilege:
                    connection.rollback()
                else:
                    connection.rollback()
                    raise RuntimeError("Writer exceeded ACL")
        require(self.observe() == overflow, "Denied ACL operation modified heartbeat")
        print("Private SELECT/INSERT/DELETE/stream UPDATE ACL negatives: PASS", flush=True)

    def stop(self):
        if self.process is None:
            return
        if self.process.poll() is None:
            require(self.identity() == self.process_start and
                    (Path("/proc") / str(self.process.pid) / "exe").resolve(strict=True)
                    == (self.bin / "postgres").resolve(strict=True), "Cannot prove owned process cleanup")
            # SIGINT requests fast PostgreSQL shutdown; do not signal other processes.
            self.process.send_signal(2)
            self.process.wait(timeout=30)
        require(self.process.poll() is not None, "Owned process not stopped")


def main():
    global psycopg, heartbeat_writer, heartbeat_transaction
    require(sys.platform.startswith("linux") and sys.version_info[:2] == (3, 12) and os.getuid() != 0
            and sys.flags.isolated and sys.flags.no_site, "Linux nonroot Python 3.12 -I -S required")
    require(len(sys.argv) == 7, "Expected PG bin, lib, share, two pinned wheels and private work parent")
    pg_bin, pg_lib, pg_share = (checked_path(value, True) for value in sys.argv[1:4])
    first, second = (checked_path(value) for value in sys.argv[4:6])
    parent = check_parent(sys.argv[6])
    require({first.name, second.name} == set(WHEELS), "Unexpected wheel names")
    for path in (first, second):
        require(hashlib.sha256(path.read_bytes()).hexdigest() == WHEELS[path.name], "Pinned wheel digest mismatch")
    base_env = {"PATH": "/usr/bin:/bin", "LC_ALL": "C.UTF-8"}
    worker_env = {**base_env, "LD_LIBRARY_PATH": str(pg_lib), "PSYCOPG_IMPL": "python"}
    if dict(os.environ) == base_env:
        os.execve(sys.executable, [sys.executable, "-I", "-S", str(Path(__file__).resolve()), *sys.argv[1:]], worker_env)
    require(dict(os.environ) == worker_env, "Unexpected environment; use env -i")
    sys.dont_write_bytecode = True
    os.umask(0o077)
    root = Path(tempfile.mkdtemp(prefix="heartbeat-rawcursor-", dir=parent))
    fixture = None
    try:
        os.environ["HOME"] = str(root)
        os.environ["TMPDIR"] = str(root)
        package_dir = root / "packages"
        package_dir.mkdir()
        unpack_wheel(first, package_dir)
        unpack_wheel(second, package_dir)
        sys.path.insert(0, str(package_dir))
        import psycopg
        require(psycopg.__version__ == "3.3.11" and psycopg.pq.__impl__ == "python"
                and psycopg.pq.version() == 170012, "Pinned psycopg/libpq version mismatch")
        mapped = {Path(line.split()[-1]).resolve() for line in Path("/proc/self/maps").read_text().splitlines()
                  if "/libpq.so" in line and line.split()[-1].startswith("/")}
        require(len(mapped) == 1 and next(iter(mapped)).is_relative_to(pg_lib), "Unexpected loaded libpq")
        print("Pinned pure Python psycopg 3.3.11 / libpq 17.12 loaded: PASS", flush=True)
        sys.path.insert(0, str(WRITER_CODE))
        import heartbeat_writer
        import heartbeat_transaction
        fixture = Fixture(root, pg_bin, pg_lib, pg_share)
        fixture.start()
        fixture.prepare()
        fixture.verify()
    finally:
        if fixture is not None:
            fixture.stop()
        shutil.rmtree(root)
    print("Owned fixture stopped and removed: PASS", flush=True)


if __name__ == "__main__":
    try:
        main()
    except BaseException:
        # Never print raw exception, query, conninfo, token or secret.
        print("RawCursor fixture failed; if cleanup could not be proven the private fixture is retained.", file=sys.stderr)
        raise SystemExit(1) from None
