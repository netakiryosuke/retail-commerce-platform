"""Disposable PG17 logical-replication test for the all seven approved public tables."""
import json
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import sys
import tempfile
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[5]
SOURCE = ROOT / "services/product-master"
CATALOG = HERE.parent / "replica-contract"
REPLICA_DDL = ROOT / "services/ec/replica-migrations/V1__create_product_replica_tables.sql"
SUB_DB = "ec_subscriber_contract_fixture"
SUB_OWNER = "ec_subscriber_fixture_owner"
SUB_OPERATOR = "ec_subscriber_fixture_operator"
RUNTIME = "ec_replica_fixture_runtime"
REPL = "product_fixture_replicator"
ADMIN = "fixture_admin"

PUBLIC = {
    "brands": "id,code,name,status,version,updated_at",
    "product_categories": "id,code,name,parent_id,status,version,updated_at",
    "tax_classifications": "id,code,name,status,version,updated_at",
    "products": "id,code,name,brand_id,category_id,status,version,updated_at",
    "skus": "id,product_id,code,jan,color,size,tax_classification_id,standard_price_yen,"
            "standard_price_type,point_earn_allowed,point_redeem_allowed,status,version,updated_at",
    "tax_rates": "id,tax_classification_id,sales_form,rate_bps,effective_from,effective_to,version,updated_at",
    "replication_heartbeats": "stream,watermark,published_at",
}
PRIVATE = ("sku_costs", "master_audits", "idempotency_records")
UUID_TABLES = tuple(table for table in PUBLIC if table != "replication_heartbeats")


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def new_port():
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
        require(port != 5432, "Refuse default database port")
        return port


class Fixture:
    def __init__(self, bin_dir):
        self.bin = bin_dir.resolve(strict=True)
        self.port = new_port()
        self.root = Path(tempfile.mkdtemp(prefix="dot53-pg-")).resolve()
        self.data = self.root / "data"
        self.log = self.root / "postgres.log"
        self.passwords = {name: secrets.token_hex(24) for name in
                          (ADMIN, "product_master_owner", "product_master_app", "product_master_cleanup",
                           SUB_OWNER, SUB_OPERATOR, RUNTIME, REPL)}
        self.markers = {db: secrets.token_hex(32) for db in ("product_master", SUB_DB)}
        self.slot = "dot53_" + secrets.token_hex(12)
        self.pub = "fixture_public_seven"
        self.sub = "fixture_subscriber"
        self.subscription_created = False
        self.slot_created = False

    def run(self, program, args, *, sql=None, env=None, timeout=30, allow_failure=False):
        clean_env = {"PATH": str(self.bin) + ":/usr/bin:/bin", "LC_ALL": "C"}
        if env:
            clean_env.update(env)
        result = subprocess.run([str(self.bin / program), *map(str, args)], input=sql, text=True,
                                capture_output=True, env=clean_env, timeout=timeout, check=False)
        if result.returncode and not allow_failure:
            detail = result.stderr.strip() or result.stdout.strip()
            for secret in [*self.passwords.values(), *self.markers.values()]:
                detail = detail.replace(secret, "[redacted]")
            raise RuntimeError(f"{program} failed: {detail[-700:]}")
        return result

    def psql(self, db, user, sql, *, allow_failure=False, extra_env=None):
        env = {"PGPASSWORD": self.passwords[user]}
        if extra_env:
            env.update(extra_env)
        return self.run("psql", ["-X", "-w", "-qAt", "-v", "ON_ERROR_STOP=1", "-h", "127.0.0.1",
                                  "-p", self.port, "-U", user, "-d", db],
                        sql=sql, env=env, allow_failure=allow_failure)

    def check_owner(self, db="postgres"):
        pidfile = self.data / "postmaster.pid"
        fields = pidfile.read_text().splitlines()
        pid = int(fields[0])
        require(Path(f"/proc/{pid}/exe").resolve(strict=True) == (self.bin / "postgres").resolve(strict=True)
                and fields[1] == str(self.data) and int(fields[3]) == self.port,
                "Cannot verify the fixture server process")
        actual = self.psql(db, ADMIN, "SHOW data_directory;").stdout.strip()
        require(actual == str(self.data), "Database data path does not match owned cluster")

    def start(self):
        self.run("pg_ctl", ["-D", self.data, "-l", self.log, "-o",
                           f"-h 127.0.0.1 -p {self.port} -c unix_socket_directories='' "
                           "-c wal_level=logical -c max_replication_slots=12 -c max_wal_senders=12 "
                           "-c max_worker_processes=12 -c max_logical_replication_workers=8 "
                           "-c log_statement=none -c log_min_error_statement=panic -c log_error_verbosity=terse",
                           "-w", "-t", 25, "start"], timeout=35)
        self.check_owner()

    def initialize(self):
        require("17." in self.run("postgres", ["--version"]).stdout, "PostgreSQL 17 is required")
        password_file = self.root / "admin-password"
        password_file.write_text(self.passwords[ADMIN] + "\n")
        password_file.chmod(0o600)
        try:
            self.run("initdb", ["-D", self.data, "--auth-host=scram-sha-256", "--auth-local=scram-sha-256",
                                "--username", ADMIN, "--pwfile", password_file, "--no-locale", "-E", "UTF8"],
                     timeout=60)
        finally:
            password_file.unlink(missing_ok=True)
        self.start()

    def catalog(self, db, owner, mode):
        marker = self.markers[db]
        self.check_owner(db)
        self.psql(db, owner, f"SET replica_contract.expected_marker='{marker}';"
                  f"SET replica_contract.mode='{mode}';\n" + (CATALOG / "verify-catalog.sql").read_text())

    def prepare(self):
        self.check_owner()
        self.psql("postgres", ADMIN, "CREATE DATABASE product_master;")
        self.psql("product_master", ADMIN, (SOURCE / "init.sql").read_text(), extra_env={
            "PRODUCT_MASTER_PASSWORD": self.passwords["product_master_app"],
            "PRODUCT_MASTER_OWNER_PASSWORD": self.passwords["product_master_owner"],
            "PRODUCT_MASTER_CLEANUP_PASSWORD": self.passwords["product_master_cleanup"],
        })
        owner = "product_master_owner"
        p = SOURCE / "src/main/resources/db/migration"
        self.psql("product_master", owner, (p / "V1__create_service_schema.sql").read_text())
        self.psql("product_master", owner, (p / "V2__create_product_master_tables.sql").read_text())
        self.psql("product_master", owner, "CREATE TABLE public.flyway_schema_history (version VARCHAR(50));")
        self.psql("product_master", owner, (p / "V3__create_mutation_records.sql").read_text())
        self.psql("product_master", owner, (p / "V4__create_tax_rates.sql").read_text())
        self.psql("product_master", owner, (p / "V5__create_replication_heartbeats.sql").read_text())
        self.psql("product_master", owner, "BEGIN;\n" +
                  (p / "V6__reject_control_characters.sql").read_text() + "\nCOMMIT;")
        for role in (SUB_OWNER, SUB_OPERATOR, RUNTIME, REPL):
            repl = "REPLICATION" if role == REPL else "NOREPLICATION"
            self.psql("postgres", ADMIN, f"CREATE ROLE {role} LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE "
                      f"{repl} NOBYPASSRLS PASSWORD '{self.passwords[role]}';")
        self.psql("postgres", ADMIN, f"CREATE DATABASE {SUB_DB} OWNER {ADMIN};")
        for db, marker in self.markers.items():
            self.psql("postgres", ADMIN, f"ALTER DATABASE {db} SET replica_contract.fixture_marker TO '{marker}';")
        self.psql(SUB_DB, ADMIN, f"REVOKE ALL ON DATABASE {SUB_DB} FROM PUBLIC; "
                  f"GRANT CONNECT ON DATABASE {SUB_DB} TO {SUB_OWNER}, {RUNTIME}, {SUB_OPERATOR}; "
                  "REVOKE ALL ON SCHEMA public FROM PUBLIC;")
        self.psql(SUB_DB, ADMIN, f"CREATE SCHEMA product_master AUTHORIZATION {SUB_OWNER};")
        self.verify_subscriber_ddl()
        self.catalog("product_master", owner, "source")
        self.catalog(SUB_DB, SUB_OWNER, "subscriber")
        require(self.psql(SUB_DB, ADMIN,
                  f"SELECT NOT has_database_privilege('{SUB_OWNER}', '{SUB_DB}', 'CREATE') "
                  f"AND (SELECT datdba = (SELECT oid FROM pg_roles WHERE rolname='{ADMIN}') "
                  f"FROM pg_database WHERE datname='{SUB_DB}');").stdout.strip() == "t",
                "Replicated-table owner retained database ownership or CREATE")
        for table in ("tax_rates", "replication_heartbeats"):
            require(self.psql("product_master", owner, f"SELECT to_regclass('product_master.{table}') IS NOT NULL;")
                    .stdout.strip() == "t", "Expected source migration table missing")
        self.denied("product_master", "product_master_app", "SELECT * FROM product_master.replication_heartbeats;")
        self.denied("product_master", "product_master_app",
                    "INSERT INTO product_master.replication_heartbeats VALUES ('forbidden-fixture', 1, now());")
        tables = ", ".join(f"product_master.{table}" for table in PUBLIC)
        self.psql("product_master", owner,
                  f"GRANT CONNECT ON DATABASE product_master TO {REPL}; "
                  f"GRANT USAGE ON SCHEMA product_master TO {REPL}; GRANT SELECT ON TABLE {tables} TO {REPL};")
        self.psql(SUB_DB, SUB_OWNER,
                  f"REVOKE ALL ON SCHEMA product_master FROM PUBLIC, {RUNTIME}; "
                  f"REVOKE ALL ON ALL TABLES IN SCHEMA product_master FROM PUBLIC, {RUNTIME}; "
                  f"GRANT USAGE ON SCHEMA product_master TO {RUNTIME}; GRANT SELECT ON TABLE {tables} TO {RUNTIME};")
        self.psql("product_master", owner, seed(1))
        self.psql("product_master", owner, private_seed())
        entries = ", ".join(f"product_master.{table} ({columns})" for table, columns in PUBLIC.items())
        self.psql("product_master", owner, f"CREATE PUBLICATION {self.pub} FOR TABLE {entries} "
                  "WITH (publish = 'insert, update, delete');")
        expected = {f"product_master.{table}": columns.split(",") for table, columns in PUBLIC.items()}
        actual = self.psql("product_master", owner,
                           f"SELECT jsonb_object_agg(schemaname || '.' || tablename, attnames)::text FROM pg_publication_tables "
                           f"WHERE pubname='{self.pub}';").stdout
        require({k: set(v) for k, v in json.loads(actual).items()} ==
                {k: set(v) for k, v in expected.items()}, "Publication columns differ")
        require(self.psql("product_master", owner,
                  f"SELECT NOT puballtables AND pubinsert AND pubupdate AND pubdelete AND NOT pubtruncate "
                  f"FROM pg_publication WHERE pubname='{self.pub}';").stdout.strip() == "t",
                "Publication operation scope differs")
        self.check_owner("product_master")
        self.psql("product_master", ADMIN,
                  f"SELECT pg_create_logical_replication_slot('{self.slot}', 'pgoutput');")
        self.slot_created = True
        conn = (f"host=127.0.0.1 port={self.port} dbname=product_master user={REPL} "
                f"password={self.passwords[REPL]} connect_timeout=5")
        require(not self.ready(1, 0, observed_second=0, max_age=5), "Absent subscription accepted")
        self.verify_operator_prerequisites(conn)
        self.psql(SUB_DB, SUB_OPERATOR, f"CREATE SUBSCRIPTION {self.sub} CONNECTION '{conn}' PUBLICATION {self.pub} "
                  f"WITH (create_slot=false, slot_name='{self.slot}', copy_data=true, run_as_owner=false);")
        self.subscription_created = True
        require(self.psql(SUB_DB, ADMIN,
                f"SELECT subowner = (SELECT oid FROM pg_roles WHERE rolname='{SUB_OPERATOR}') "
                f"AND NOT subrunasowner AND subpasswordrequired FROM pg_subscription "
                f"WHERE subname='{self.sub}';").stdout.strip() == "t",
                "Unexpected subscription owner or security options")

    def verify_subscriber_ddl(self):
        ddl = REPLICA_DDL.read_text()
        marker = self.markers[SUB_DB]
        fixture_guard = f"""
            DO $fixture_guard$
            BEGIN
                IF current_database() <> '{SUB_DB}'
                    OR current_setting('replica_contract.fixture_marker', true) IS DISTINCT FROM '{marker}'
                    OR NOT EXISTS (
                        SELECT 1 FROM pg_database database
                        INNER JOIN pg_db_role_setting setting ON setting.setdatabase = database.oid
                        WHERE database.datname = current_database() AND setting.setrole = 0
                            AND setting.setconfig @> ARRAY['replica_contract.fixture_marker={marker}']
                    ) THEN
                    RAISE EXCEPTION 'Subscriber DDL fixture identity mismatch';
                END IF;
            END;
            $fixture_guard$;
        """
        def apply(user, expected_db=None, expected_owner=None, expected_error=None):
            self.check_owner(SUB_DB)
            settings = (f"SET ec_replica.expected_database='{expected_db}';" if expected_db else "")
            settings += (f"SET ec_replica.expected_owner='{expected_owner}';" if expected_owner else "")
            result = self.psql(SUB_DB, user, fixture_guard + settings + ddl, allow_failure=expected_error is not None)
            if expected_error is not None:
                require(result.returncode != 0 and expected_error in result.stderr,
                        "Subscriber DDL failed to reject invalid prerequisites")

        guard_error = "Subscriber replica owner or target prerequisites not satisfied"
        count_sql = ("SELECT count(*) FROM pg_class relation JOIN pg_namespace namespace "
                     "ON namespace.oid=relation.relnamespace WHERE namespace.nspname='product_master';")
        apply(SUB_OWNER, expected_error=guard_error)
        apply(SUB_OWNER, "wrong_fixture_database", SUB_OWNER, guard_error)
        apply(SUB_OWNER, SUB_DB, RUNTIME, guard_error)
        apply(RUNTIME, SUB_DB, RUNTIME, guard_error)
        apply(ADMIN, SUB_DB, ADMIN, guard_error)
        self.psql(SUB_DB, ADMIN, f"GRANT CREATE ON DATABASE {SUB_DB} TO {SUB_OWNER};")
        apply(SUB_OWNER, SUB_DB, SUB_OWNER, guard_error)
        self.psql(SUB_DB, ADMIN, f"REVOKE CREATE ON DATABASE {SUB_DB} FROM {SUB_OWNER};")
        require(self.psql(SUB_DB, ADMIN, count_sql).stdout.strip() == "0",
                "Rejected DDL with database CREATE created replica relations")
        self.psql(SUB_DB, SUB_OWNER, f"GRANT USAGE ON SCHEMA product_master TO {RUNTIME};")
        apply(SUB_OWNER, SUB_DB, SUB_OWNER, guard_error)
        self.psql(SUB_DB, SUB_OWNER, f"REVOKE USAGE ON SCHEMA product_master FROM {RUNTIME};")
        self.psql(SUB_DB, SUB_OWNER, f"ALTER DEFAULT PRIVILEGES IN SCHEMA product_master "
                  f"GRANT SELECT ON TABLES TO {RUNTIME};")
        apply(SUB_OWNER, SUB_DB, SUB_OWNER, "Unexpected subscriber replica table default privileges")
        self.psql(SUB_DB, SUB_OWNER, f"ALTER DEFAULT PRIVILEGES IN SCHEMA product_master "
                  f"REVOKE SELECT ON TABLES FROM {RUNTIME};")
        require(self.psql(SUB_DB, ADMIN, count_sql).stdout.strip() == "0",
                "Rejected DDL created replica relations")
        apply(SUB_OWNER, SUB_DB, SUB_OWNER)
        apply(SUB_OWNER, SUB_DB, SUB_OWNER, guard_error)
        print("Standalone subscriber DDL: owner/target/ACL/rerun rejection, rollback and creation: PASS")

    def grant_replica_owner_set_role(self):
        self.psql(SUB_DB, ADMIN,
                  f"GRANT {SUB_OWNER} TO {SUB_OPERATOR} WITH INHERIT FALSE, SET TRUE, ADMIN FALSE;")

    def verify_operator_prerequisites(self, conn):
        # A disabled, connection-free CREATE cannot contact the publisher.
        probe = (f"CREATE SUBSCRIPTION {self.sub} CONNECTION '{conn}' PUBLICATION {self.pub} "
                 "WITH (connect=false, enabled=false, create_slot=false, slot_name=NONE);")
        for grant in (None, f"GRANT pg_create_subscription TO {SUB_OPERATOR};"):
            if grant is not None:
                self.psql(SUB_DB, ADMIN, grant)
            result = self.psql(SUB_DB, SUB_OPERATOR, probe, allow_failure=True)
            if result.returncode == 0:
                self.subscription_created = True
            require(result.returncode != 0 and "permission denied" in result.stderr.lower(),
                    "CREATE SUBSCRIPTION unexpectedly allowed before required privileges")
        self.psql(SUB_DB, ADMIN, f"GRANT CREATE ON DATABASE {SUB_DB} TO {SUB_OPERATOR};")
        self.psql(SUB_DB, SUB_OWNER, f"GRANT USAGE ON SCHEMA product_master TO {SUB_OPERATOR};")
        self.denied(SUB_DB, SUB_OPERATOR, f"SET ROLE {SUB_OWNER};")
        self.grant_replica_owner_set_role()
        require(self.psql(SUB_DB, SUB_OPERATOR,
                  f"SET ROLE {SUB_OWNER}; SELECT current_user='{SUB_OWNER}'; RESET ROLE;").stdout.strip() == "t",
                "Required SET ROLE capability missing")
        require(self.psql(SUB_DB, ADMIN,
                  f"SELECT NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls) "
                  f"FROM pg_roles WHERE rolname='{SUB_OPERATOR}';").stdout.strip() == "t",
                "Subscription operator is overprivileged")
        require(self.psql(SUB_DB, ADMIN,
                  f"SELECT count(*)=2 AND count(*) FILTER (WHERE r.rolname='pg_create_subscription')=1 "
                  f"AND count(*) FILTER (WHERE r.rolname='{SUB_OWNER}' AND set_option AND NOT inherit_option "
                  f"AND NOT admin_option)=1 FROM pg_auth_members m "
                  f"JOIN pg_roles r ON r.oid=m.roleid JOIN pg_roles member ON member.oid=m.member "
                  f"WHERE member.rolname='{SUB_OPERATOR}';").stdout.strip() == "t",
                "Subscription operator role memberships differ")
        self.denied("product_master", SUB_OPERATOR, "SELECT 1;")
        self.denied(SUB_DB, SUB_OPERATOR, "SELECT * FROM product_master.brands;")
        print("Non-superuser subscription creation prerequisites and SET ROLE separation: PASS")

    def verify_operator_apply(self):
        # Removing exactly the test-only SET membership must stop apply, even though the subscription remains enabled.
        before = self.snapshot(SUB_DB, SUB_OWNER)
        count_sql = (f"SELECT apply_error_count FROM pg_stat_subscription_stats "
                     f"WHERE subname='{self.sub}';")
        errors = int(self.psql(SUB_DB, ADMIN, count_sql).stdout.strip())
        self.psql(SUB_DB, ADMIN, f"REVOKE {SUB_OWNER} FROM {SUB_OPERATOR};")
        self.denied(SUB_DB, SUB_OPERATOR, f"SET ROLE {SUB_OWNER};")
        self.psql("product_master", "product_master_owner", update(1))
        self.source_rows({1: 3})
        self.wait(lambda: int(self.psql(SUB_DB, ADMIN, count_sql).stdout.strip()) > errors,
                  "Apply error without SET ROLE capability")
        require(before == self.snapshot(SUB_DB, SUB_OWNER) and not self.matched(),
                "Apply succeeded without required SET ROLE")
        self.grant_replica_owner_set_role()
        self.wait(self.matched, "Apply recovered after SET ROLE capability restored")
        require(self.ready(1, 3, observed_second=3, max_age=5), "Restored non-superuser apply not ready")
        print("No superuser subscription/apply role required; role-loss failure closed and recovered: PASS")

    def snapshot(self, db, user):
        entries = ", ".join(f"'{table}', (SELECT jsonb_agg(to_jsonb(t) ORDER BY "
                            f"{'stream' if table == 'replication_heartbeats' else 'id'}) "
                            f"FROM product_master.{table} t)" for table in PUBLIC)
        return self.psql(db, user, f"SET TIME ZONE 'UTC'; SELECT jsonb_build_object({entries})::text;").stdout.strip()

    def wait(self, condition, description):
        deadline = time.monotonic() + 40
        while time.monotonic() < deadline:
            if condition():
                print(description + ": PASS")
                return
            time.sleep(0.2)
        raise RuntimeError(description + ": timeout")

    def matched(self):
        return self.snapshot("product_master", "product_master_owner") == self.snapshot(SUB_DB, SUB_OWNER)

    def source_rows(self, expected_versions):
        rows = json.loads(self.snapshot("product_master", "product_master_owner"))
        for group, table in enumerate(UUID_TABLES, 1):
            expected = {identifier(group, ordinal): version for ordinal, version in expected_versions.items()}
            actual = {row["id"]: row["version"] for row in (rows[table] or [])}
            require(actual == expected, f"Source fixture mutation differs: {table}")
        for row in rows["skus"]:
            require(row["point_earn_allowed"] == (row["version"] % 2 == 0)
                    and row["point_redeem_allowed"] == (row["version"] % 2 == 1),
                    "Source point flags differ")
        for row in rows["tax_rates"]:
            ordinal = int(row["id"][-8:], 16)
            require(row["tax_classification_id"] == identifier(3, ordinal) and row["sales_form"] == "DELIVERY"
                    and row["rate_bps"] == 800 + expected_versions[ordinal]
                    and row["effective_from"] == "2027-01-01" and row["effective_to"] is None,
                    "Source tax rate fixture differs")
        expected = {fixture_stream(ordinal): (ordinal * 100 + version,
                    f"2027-01-01T00:00:{version:02d}+00:00")
                    for ordinal, version in expected_versions.items()}
        actual = {row["stream"]: (row["watermark"], row["published_at"])
                  for row in (rows["replication_heartbeats"] or [])}
        require(actual == expected, "Source synthetic heartbeat fixture differs")

    def ready(self, ordinal, version, *, observed_second, max_age):
        # Fixture-only observer: ADMIN reads subscription catalogs, not the EC runtime.
        # All inputs are synthetic; these are not operational stream/clock/lag/version policies.
        expected_tables = ", ".join(f"('product_master.{table}'::regclass)" for table in PUBLIC)
        versions = " AND ".join(
            f"EXISTS (SELECT 1 FROM product_master.{table} WHERE id='{identifier(group, ordinal)}' "
            f"AND version={version})" for group, table in enumerate(UUID_TABLES, 1))
        return self.psql(SUB_DB, ADMIN, f"""
            WITH expected(relid) AS (VALUES {expected_tables}),
            subscription AS (
                SELECT oid, subenabled FROM pg_subscription
                WHERE subdbid = (SELECT oid FROM pg_database WHERE datname = current_database())
                    AND subname = '{self.sub}'
            )
            SELECT COALESCE((SELECT subenabled FROM subscription), FALSE)
                AND (SELECT count(*) FROM pg_subscription_rel relation
                    JOIN subscription ON subscription.oid = relation.srsubid) = 7
                AND NOT EXISTS (
                    SELECT 1 FROM expected
                    WHERE NOT EXISTS (
                        SELECT 1 FROM pg_subscription_rel relation
                        JOIN subscription ON subscription.oid = relation.srsubid
                        WHERE relation.srrelid = expected.relid AND relation.srsubstate = 'r'
                    )
                )
                AND EXISTS (
                    SELECT 1 FROM product_master.replication_heartbeats
                    WHERE stream = '{fixture_stream(ordinal)}'
                        AND TIMESTAMPTZ '2027-01-01T00:00:00Z' + {observed_second} * INTERVAL '1 second'
                            - published_at BETWEEN INTERVAL '0 seconds' AND {max_age} * INTERVAL '1 second'
                )
                AND {versions};
        """).stdout.strip() == "t"

    def verify_cc_replication(self):
        self.check_owner("product_master")
        self.check_owner(SUB_DB)
        source = "product_master_app"
        before = self.snapshot("product_master", "product_master_owner")
        targets = (
            ("brands", "code", 1), ("brands", "name", 1),
            ("product_categories", "code", 2), ("product_categories", "name", 2),
            ("tax_classifications", "code", 3), ("tax_classifications", "name", 3),
            ("products", "code", 4), ("products", "name", 4),
            ("skus", "code", 5), ("skus", "color", 5), ("skus", "size", 5),
        )
        entries = ", ".join(f"('{table}', '{column}', '{table}_{column}_no_cc', '{identifier(group, 1)}'::uuid)"
                            for table, column, group in targets)
        self.psql("product_master", source, f"""
            DO $cc$
            DECLARE
                target RECORD;
                codepoint INTEGER;
                value TEXT;
                rejected_constraint TEXT;
                rejected_count INTEGER := 0;
            BEGIN
                FOR target IN SELECT * FROM (VALUES {entries}) AS t(table_name, column_name, constraint_name, id)
                LOOP
                    FOR codepoint IN SELECT generate_series(1,31) UNION ALL SELECT generate_series(127,159)
                    LOOP
                        FOREACH value IN ARRAY ARRAY[chr(codepoint)||'AB','A'||chr(codepoint)||'B','AB'||chr(codepoint)]
                        LOOP
                            BEGIN
                                EXECUTE format('UPDATE product_master.%I SET %I=$1 WHERE id=$2',
                                               target.table_name, target.column_name) USING value,target.id;
                                RAISE EXCEPTION 'Cc publisher update accepted';
                            EXCEPTION WHEN check_violation THEN
                                GET STACKED DIAGNOSTICS rejected_constraint = CONSTRAINT_NAME;
                                IF rejected_constraint IS DISTINCT FROM target.constraint_name THEN
                                    RAISE EXCEPTION 'Cc publisher rejected by unexpected constraint';
                                END IF;
                                rejected_count := rejected_count+1;
                            END;
                        END LOOP;
                    END LOOP;
                END LOOP;
                IF rejected_count <> 2112 THEN
                    RAISE EXCEPTION 'Cc publisher coverage mismatch';
                END IF;
            END;
            $cc$;
        """)
        require(self.snapshot("product_master", "product_master_owner") == before
                and self.snapshot(SUB_DB, RUNTIME) == before,
                "Rejected publisher updates changed source or subscriber")
        print("Publisher Cc rejection 2112 cases; subscriber unchanged: PASS")

        for ordinal, raw in enumerate((" raw AＡé é ‍﻿🛍~ ", " raw aＡé é ‍﻿𠮷~ "), 1):
            expected = raw.encode("utf-8").hex()
            literal = f"convert_from(decode('{expected}','hex'),'UTF8')"
            statements = [f"UPDATE product_master.{table} SET {column}={literal} "
                          f"WHERE id='{identifier(group, 1)}';" for table, column, group in targets]
            self.psql("product_master", source, "BEGIN;" + "".join(statements) + "COMMIT;")
            self.wait(self.matched, f"Permitted raw Unicode propagation {ordinal}")
            for table, column, group in targets:
                query = (f"SELECT encode(convert_to({column},'UTF8'),'hex') FROM product_master.{table} "
                         f"WHERE id='{identifier(group, 1)}';")
                require(self.psql("product_master", source, query).stdout.strip() == expected
                        and self.psql(SUB_DB, RUNTIME, query).stdout.strip() == expected,
                        "Permitted Unicode changed in publisher or subscriber")
        print("All 11 published business text columns preserve exact UTF-8 bytes: PASS")

    def verification(self):
        self.source_rows({1: 0})
        self.wait(lambda: self.psql(SUB_DB, ADMIN,
                  "SELECT count(*)=7 AND bool_and(srsubstate='r') FROM pg_subscription_rel;").stdout.strip() == "t"
                  and self.matched(), "Initial copy of seven tables")
        require(self.ready(1, 0, observed_second=0, max_age=5), "Ready initial copy rejected")
        require(not self.ready(1, 1, observed_second=0, max_age=5), "Missing required versions accepted")
        require(not self.ready(1, 0, observed_second=6, max_age=5), "Synthetic stale heartbeat accepted")
        print("Absent subscription, initial readiness, missing version and synthetic lag checks: PASS")
        source = "product_master_owner"
        self.psql("product_master", source, seed(2))
        self.source_rows({1: 0, 2: 0})
        self.wait(self.matched, "INSERT propagation")
        self.psql("product_master", source, update(2))
        self.source_rows({1: 0, 2: 1})
        self.wait(self.matched, "UPDATE propagation")
        self.psql("product_master", source, delete(2))
        self.source_rows({1: 0})
        self.wait(self.matched, "DELETE propagation")
        self.psql(SUB_DB, SUB_OPERATOR, f"ALTER SUBSCRIPTION {self.sub} DISABLE;")
        self.wait(lambda: self.psql(SUB_DB, ADMIN,
                  f"SELECT NOT EXISTS (SELECT 1 FROM pg_stat_subscription WHERE subname='{self.sub}' AND pid IS NOT NULL);")
                  .stdout.strip() == "t", "Subscription stopped")
        before = self.snapshot(SUB_DB, SUB_OWNER)
        self.psql("product_master", source, update(1))
        self.source_rows({1: 1})
        require(before == self.snapshot(SUB_DB, SUB_OWNER) and not self.matched(), "Stopped subscriber changed")
        require(not self.ready(1, 0, observed_second=0, max_age=5),
                "Disabled subscription accepted despite fresh heartbeat and matching versions")
        require(not self.ready(1, 1, observed_second=1, max_age=5), "Unreplicated required version accepted")
        self.psql(SUB_DB, SUB_OPERATOR, f"ALTER SUBSCRIPTION {self.sub} ENABLE;")
        self.wait(self.matched, "Subscription restarted and caught up")
        require(self.ready(1, 1, observed_second=1, max_age=5), "Caught-up subscription rejected")
        self.check_owner()
        self.run("pg_ctl", ["-D", self.data, "-m", "fast", "-w", "-t", 25, "stop"], timeout=35)
        self.start()
        self.psql("product_master", source, update(1))
        self.source_rows({1: 2})
        self.wait(self.matched, "Cluster restarted and replicated new change")
        require(self.ready(1, 2, observed_second=2, max_age=5), "Restarted subscription rejected")
        self.psql("product_master", source,
                  f"DELETE FROM product_master.replication_heartbeats WHERE stream='{fixture_stream(1)}';")
        self.wait(self.matched, "Missing heartbeat propagated")
        require(not self.ready(1, 2, observed_second=2, max_age=5), "Missing heartbeat accepted")
        self.psql("product_master", source,
                  f"INSERT INTO product_master.replication_heartbeats VALUES ('{fixture_stream(1)}', 102, "
                  "TIMESTAMPTZ '2027-01-01T00:00:02Z');")
        self.wait(self.matched, "Restored synthetic heartbeat propagated")
        require(self.ready(1, 2, observed_second=2, max_age=5), "Restored heartbeat rejected")
        self.source_rows({1: 2})
        print("Disabled/unsynced, recovery and missing heartbeat readiness checks: PASS")
        self.psql("product_master", source,
                  f"ALTER PUBLICATION {self.pub} DROP TABLE product_master.brands;")
        self.psql(SUB_DB, SUB_OPERATOR, f"ALTER SUBSCRIPTION {self.sub} REFRESH PUBLICATION WITH (copy_data=false);")
        require(self.matched() and not self.ready(1, 2, observed_second=2, max_age=5),
                "Six registered tables accepted despite matching data and heartbeat")
        self.psql("product_master", source,
                  f"ALTER PUBLICATION {self.pub} ADD TABLE product_master.brands ({PUBLIC['brands']});")
        self.psql(SUB_DB, SUB_OPERATOR, f"ALTER SUBSCRIPTION {self.sub} REFRESH PUBLICATION WITH (copy_data=false);")
        self.wait(lambda: self.ready(1, 2, observed_second=2, max_age=5),
                  "All seven registered relations restored")

        for table in PRIVATE:
            require(self.psql("product_master", source, f"SELECT count(*) FROM product_master.{table};").stdout.strip() == "1",
                    "Private source fixture absent")
            require(self.psql(SUB_DB, SUB_OWNER, f"SELECT to_regclass('product_master.{table}') IS NULL;")
                    .stdout.strip() == "t", "Private relation leaked")
            self.denied("product_master", REPL, f"SELECT * FROM product_master.{table};")
        for table in PUBLIC:
            qualified = f"product_master.{table}"
            require(self.psql("product_master", source,
                    f"SELECT has_table_privilege('{REPL}', '{qualified}', 'SELECT') "
                    f"AND NOT has_table_privilege('{REPL}', '{qualified}', "
                    "'INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER,MAINTAIN');").stdout.strip() == "t",
                    "Publisher fixture replicator privilege differs")
            require(self.psql(SUB_DB, SUB_OWNER,
                    f"SELECT has_table_privilege('{RUNTIME}', '{qualified}', 'SELECT') "
                    f"AND NOT has_table_privilege('{RUNTIME}', '{qualified}', "
                    "'INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER,MAINTAIN');").stdout.strip() == "t",
                    "Subscriber fixture runtime privilege differs")
        self.denied("product_master", REPL,
                    "UPDATE product_master.tax_rates SET rate_bps=rate_bps WHERE FALSE;")
        self.denied("product_master", REPL,
                    "INSERT INTO product_master.replication_heartbeats VALUES ('forbidden-fixture', 1, now());")
        self.denied("product_master", RUNTIME, "SELECT 1;")
        require(self.snapshot(SUB_DB, RUNTIME) == self.snapshot(SUB_DB, SUB_OWNER), "Runtime read mismatch")
        for statement in ("INSERT INTO product_master.brands VALUES (NULL,NULL,NULL,NULL,NULL,NULL);",
                          "UPDATE product_master.skus SET version=version WHERE FALSE;",
                          "DELETE FROM product_master.products WHERE FALSE;",
                          "TRUNCATE product_master.tax_classifications;",
                          "UPDATE product_master.tax_rates SET rate_bps=rate_bps WHERE FALSE;",
                          "INSERT INTO product_master.replication_heartbeats VALUES ('forbidden-fixture', 1, now());",
                          "DELETE FROM product_master.replication_heartbeats WHERE FALSE;",
                          "TRUNCATE product_master.replication_heartbeats;",
                          "CREATE TABLE product_master.forbidden_fixture (id INTEGER);"):
            self.denied(SUB_DB, RUNTIME, statement)
        print("Private source tables not replicated; runtime read-only/source connect denied: PASS")
        require(self.psql(SUB_DB, RUNTIME,
                  f"SELECT subenabled AND NOT subrunasowner FROM pg_subscription WHERE subname='{self.sub}';")
                .stdout.strip() == "t", "Runtime cannot see non-secret subscription status")
        self.denied(SUB_DB, RUNTIME, f"SELECT subconninfo FROM pg_subscription WHERE subname='{self.sub}';")
        self.denied(SUB_DB, SUB_OPERATOR, f"SELECT subconninfo FROM pg_subscription WHERE subname='{self.sub}';")
        print("Non-secret catalog status visible; connection information denied: PASS")
        self.verify_operator_apply()
        self.verify_cc_replication()
        print("Tax rate and synthetic heartbeat rows replicated; no operational heartbeat policy implemented")

    def denied(self, db, user, sql):
        result = self.psql(db, user, sql, allow_failure=True)
        require(result.returncode != 0 and "permission denied" in result.stderr.lower(), "Expected permission denial")

    def cleanup(self):
        if not (self.data / "postmaster.pid").exists():
            shutil.rmtree(self.root)
            return
        self.check_owner()
        try:
            if self.subscription_created:
                self.psql(SUB_DB, SUB_OPERATOR, f"ALTER SUBSCRIPTION {self.sub} DISABLE;")
                self.wait(lambda: self.psql("product_master", ADMIN,
                    f"SELECT NOT active FROM pg_replication_slots WHERE slot_name='{self.slot}';").stdout.strip()
                    == "t", "Fixture slot inactive")
                self.psql(SUB_DB, SUB_OPERATOR, f"ALTER SUBSCRIPTION {self.sub} SET (slot_name=NONE);")
                self.psql(SUB_DB, SUB_OPERATOR, f"DROP SUBSCRIPTION {self.sub};")
            if self.slot_created:
                self.psql("product_master", ADMIN, f"SELECT pg_drop_replication_slot('{self.slot}');")
                require(self.psql("product_master", ADMIN, f"SELECT count(*) FROM pg_replication_slots "
                        f"WHERE slot_name='{self.slot}';").stdout.strip() == "0", "Fixture slot remains")
        finally:
            self.check_owner()
            self.run("pg_ctl", ["-D", self.data, "-m", "fast", "-w", "-t", 25, "stop"], timeout=35)
            shutil.rmtree(self.root)
            print("Owned fixture cluster stopped and removed")


def identifier(group, ordinal):
    return f"00000000-0000-7000-8000-{group:04x}{ordinal:08x}"


def fixture_stream(n):
    return f"synthetic-fixture-{n}"


def seed(n):
    b, c, t, p, s, rate = (identifier(group, n) for group in range(1, 7))
    return f"""
    BEGIN;
    INSERT INTO product_master.brands VALUES ('{b}','B{n}','brand','ACTIVE',0,now());
    INSERT INTO product_master.product_categories VALUES ('{c}','C{n}','category',NULL,'ACTIVE',0,now());
    INSERT INTO product_master.tax_classifications VALUES ('{t}','T{n}','tax','ACTIVE',0,now());
    INSERT INTO product_master.products VALUES ('{p}','P{n}','product','{b}','{c}','ACTIVE',0,now());
    INSERT INTO product_master.skus (id,product_id,code,jan,color,size,tax_classification_id,standard_price_yen,
            standard_price_type,point_earn_allowed,point_redeem_allowed,status,version,updated_at)
    VALUES ('{s}','{p}','S{n}',NULL,NULL,NULL,'{t}',100,'INCLUSIVE',TRUE,FALSE,'ACTIVE',0,now());
    INSERT INTO product_master.tax_rates (id,tax_classification_id,sales_form,rate_bps,effective_from,effective_to,
            version,updated_at)
    VALUES ('{rate}','{t}','DELIVERY',800,DATE '2027-01-01',NULL,0,now());
    INSERT INTO product_master.replication_heartbeats (stream,watermark,published_at)
    VALUES ('{fixture_stream(n)}',{n * 100},TIMESTAMPTZ '2027-01-01T00:00:00Z');
    COMMIT;
    """


def update(n):
    updates = [f"UPDATE product_master.{table} SET version=version+1,updated_at=now() "
               f"WHERE id='{identifier(group,n)}';"
               for group, table in enumerate(UUID_TABLES, 1)]
    updates.append(f"UPDATE product_master.skus SET point_earn_allowed=NOT point_earn_allowed,"
                   f"point_redeem_allowed=NOT point_redeem_allowed WHERE id='{identifier(5,n)}';")
    updates.append(f"UPDATE product_master.tax_rates SET rate_bps=rate_bps+1 WHERE id='{identifier(6,n)}';")
    updates.append("UPDATE product_master.replication_heartbeats SET watermark=watermark+1,"
                   f"published_at=published_at+INTERVAL '1 second' WHERE stream='{fixture_stream(n)}';")
    return "BEGIN;" + "".join(updates) + "COMMIT;"


def delete(n):
    return ("BEGIN;" + "".join(f"DELETE FROM product_master.{table} WHERE id='{identifier(group,n)}';"
                               for group, table in reversed(list(enumerate(UUID_TABLES, 1))))
            + f"DELETE FROM product_master.replication_heartbeats WHERE stream='{fixture_stream(n)}';COMMIT;")


def private_seed():
    return f"""
    INSERT INTO product_master.sku_costs VALUES ('{identifier(6,1)}','{identifier(5,1)}',50,now(),NULL,0,now());
    INSERT INTO product_master.master_audits VALUES ('{identifier(7,1)}','PRODUCT','{identifier(4,1)}',0,
            'fixture','CREATED','fixture',now());
    INSERT INTO product_master.idempotency_records VALUES ('{'a'*64}','createProduct','{'b'*64}','{'c'*64}',
            'fixture','{identifier(4,1)}','SUCCEEDED',now());
    """


def main():
    require(len(sys.argv) == 2 and sys.platform.startswith("linux"),
            "Usage (Linux): python3 run.py /path/to/postgresql/17/bin")
    fixture = Fixture(Path(sys.argv[1]))
    try:
        fixture.initialize()
        fixture.prepare()
        fixture.verification()
    finally:
        fixture.cleanup()


if __name__ == "__main__":
    main()
