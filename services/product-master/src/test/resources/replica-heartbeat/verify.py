"""#53 heartbeat tick candidate proof; no scheduler or operational configuration."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
from pathlib import Path
import runpy
import secrets
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[5]
SOURCE = ROOT / "services/product-master"
SUPPORT = runpy.run_path(str(ROOT / "services/ec/src/test/resources/replica-partial/run.py"))
Fixture = SUPPORT["Fixture"]
require = SUPPORT["require"]
ADMIN = SUPPORT["ADMIN"]
OWNER = "product_master_owner"
WRITER = "heartbeat_fixture_writer"
WRITER_CODE = runpy.run_path(str(ROOT / "services/product-master/replica-heartbeat-writer/heartbeat_writer.py"))
STREAM = "'" + WRITER_CODE["STREAM"] + "'"
TABLE = "product_master.replication_heartbeats"


def prepare(fixture):
    fixture.check_owner()
    fixture.psql("postgres", ADMIN, "CREATE DATABASE product_master;")
    fixture.psql("product_master", ADMIN, (SOURCE / "init.sql").read_text(), extra_env={
        "PRODUCT_MASTER_PASSWORD": fixture.passwords["product_master_app"],
        "PRODUCT_MASTER_OWNER_PASSWORD": fixture.passwords[OWNER],
        "PRODUCT_MASTER_CLEANUP_PASSWORD": fixture.passwords["product_master_cleanup"],
    })
    migrations = SOURCE / "src/main/resources/db/migration"
    for name in ("V1__create_service_schema.sql", "V2__create_product_master_tables.sql"):
        fixture.psql("product_master", OWNER, (migrations / name).read_text())
    fixture.psql("product_master", OWNER, "CREATE TABLE public.flyway_schema_history (version VARCHAR(50));")
    for name in ("V3__create_mutation_records.sql", "V4__create_tax_rates.sql",
                 "V5__create_replication_heartbeats.sql"):
        fixture.psql("product_master", OWNER, (migrations / name).read_text())
    fixture.passwords[WRITER] = secrets.token_hex(24)
    fixture.psql("product_master", ADMIN, f"CREATE ROLE {WRITER} LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE "
                 f"NOREPLICATION NOBYPASSRLS PASSWORD '{fixture.passwords[WRITER]}';")
    fixture.psql("product_master", OWNER, f"GRANT CONNECT ON DATABASE product_master TO {WRITER}; "
                 f"GRANT USAGE ON SCHEMA product_master TO {WRITER}; "
                 f"GRANT SELECT (stream, watermark, published_at), UPDATE (watermark, published_at) "
                 f"ON {TABLE} TO {WRITER};")


def verify(fixture):
    candidate = "PREPARE advance_heartbeat(VARCHAR) AS\n" + WRITER_CODE["ADVANCE_SQL"]

    def owner(sql):
        return fixture.psql("product_master", OWNER, sql).stdout.strip()

    def observed():
        return owner(f"SELECT watermark,published_at FROM {TABLE} WHERE stream={STREAM};")

    def tick(stream=STREAM, suffix=""):
        return fixture.psql("product_master", WRITER,
                            candidate + f"EXECUTE advance_heartbeat({stream});" + suffix).stdout.strip()

    def rejected(stream=STREAM):
        before = observed()
        require(tick(stream) == "" and observed() == before, "Rejected tick changed the stream")

    def seed(value, stamp="statement_timestamp()-INTERVAL '1 minute'"):
        owner(f"DELETE FROM {TABLE} WHERE stream={STREAM}; "
              f"INSERT INTO {TABLE} VALUES ({STREAM},{value},{stamp});")

    require(observed() == "", "Unexpected initial row")
    rejected()
    seed(1)
    require(tick().split("|")[0] == "2", "Single tick did not advance")
    require(tick().split("|")[0] == "3", "Second tick did not advance")
    rejected("'other-synthetic-stream'")
    rejected("NULL")
    print("Missing or unexpected stream and ordinary monotonic tick: PASS")
    seed(-1)
    rejected()
    seed(9223372036854775806)
    require(tick().split("|")[0] == "9223372036854775807", "Last representable increment failed")
    rejected()
    seed(10, "statement_timestamp()+INTERVAL '1 day'")
    rejected()
    print("Negative/overflow/future stored timestamp reject without mutation: PASS")

    seed(20)
    with ThreadPoolExecutor(max_workers=2) as executor:
        first = executor.submit(lambda: fixture.psql("product_master", WRITER,
                "BEGIN;" + candidate + f"EXECUTE advance_heartbeat({STREAM});"
                "SELECT pg_sleep(4); COMMIT;").stdout.strip())
        fixture.wait(lambda: fixture.psql("product_master", ADMIN,
                     f"SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE usename='{WRITER}' "
                     "AND wait_event='PgSleep');").stdout.strip() == "t", "First tick holds row lock")
        second = executor.submit(tick)
        fixture.wait(lambda: fixture.psql("product_master", ADMIN,
                     f"SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE usename='{WRITER}' "
                     "AND wait_event_type='Lock');").stdout.strip() == "t", "Second tick waits for row lock")
        first_row = first.result()
        second_row = second.result()
    require(first_row.split("|")[0] == "21" and second_row.split("|")[0] == "22"
            and observed() == second_row, "Concurrent writers lost increments")
    require(datetime.fromisoformat(first_row.split("|")[1]) <= datetime.fromisoformat(second_row.split("|")[1]),
            "Concurrent heartbeat time moved backwards")
    print("Actual overlapping transactions serialize increments and timestamp: PASS")

    previous = observed()
    fixture.check_owner()
    fixture.run("pg_ctl", ["-D", fixture.data, "-m", "fast", "-w", "-t", 25, "stop"], timeout=35)
    fixture.start()
    require(observed() == previous and tick().split("|")[0] == "23", "Restart reset watermark")
    owner(f"DELETE FROM {TABLE} WHERE stream={STREAM};")
    rejected()
    require(owner(f"SELECT count(*) FROM {TABLE};") == "0", "Missing row was recreated")
    print("Restart preserves watermark and missing row is never reinitialized: PASS")

    fixture.denied("product_master", "product_master_app", f"SELECT * FROM {TABLE};")
    for statement in (f"INSERT INTO {TABLE} VALUES ({STREAM},1,now());",
                      f"DELETE FROM {TABLE};",
                      f"UPDATE {TABLE} SET stream='forbidden';",
                      "SELECT * FROM product_master.sku_costs;",
                      "UPDATE product_master.skus SET version=version WHERE FALSE;"):
        fixture.denied("product_master", WRITER, statement)
    seed(30)
    before = observed()
    owner(f"REVOKE UPDATE (watermark, published_at) ON {TABLE} FROM {WRITER};")
    fixture.denied("product_master", WRITER, candidate + f"EXECUTE advance_heartbeat({STREAM});")
    require(observed() == before, "Revoked writer changed heartbeat")
    print("Synthetic writer limited privileges and role revocation: PASS")


def main():
    require(len(sys.argv) == 2 and sys.platform.startswith("linux"),
            "Usage (Linux): python3 verify.py /path/to/postgresql/17/bin")
    fixture = Fixture(Path(sys.argv[1]))
    try:
        fixture.initialize()
        prepare(fixture)
        verify(fixture)
    finally:
        fixture.cleanup()


if __name__ == "__main__":
    main()
