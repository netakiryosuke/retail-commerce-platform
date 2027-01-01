"""#182 Cc前方migrationの使い捨てPostgreSQL検証。"""
from pathlib import Path
import runpy
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[5]
SOURCE = ROOT / "services/product-master"
SUPPORT = runpy.run_path(str(ROOT / "services/ec/src/test/resources/replica-partial/run.py"))
Fixture = SUPPORT["Fixture"]
require = SUPPORT["require"]
ADMIN = SUPPORT["ADMIN"]
OWNER = "product_master_owner"
APP = "product_master_app"
DB = "product_master"
MIGRATIONS = SOURCE / "src/main/resources/db/migration"
CC_MIGRATION = MIGRATIONS / "V6__reject_control_characters.sql"
GUARD_ERROR = "Product master migration owner prerequisites not satisfied"
CONSTRAINTS = (
    "brands_code_no_cc", "brands_name_no_cc",
    "product_categories_code_no_cc", "product_categories_name_no_cc",
    "tax_classifications_code_no_cc", "tax_classifications_name_no_cc",
    "products_code_no_cc", "products_name_no_cc",
    "skus_code_no_cc", "skus_color_no_cc", "skus_size_no_cc",
)


def prepare(fixture):
    fixture.check_owner()
    fixture.psql("postgres", ADMIN, f"CREATE DATABASE {DB};")
    fixture.psql(DB, ADMIN, (SOURCE / "init.sql").read_text(), extra_env={
        "PRODUCT_MASTER_PASSWORD": fixture.passwords[APP],
        "PRODUCT_MASTER_OWNER_PASSWORD": fixture.passwords[OWNER],
        "PRODUCT_MASTER_CLEANUP_PASSWORD": fixture.passwords["product_master_cleanup"],
    })
    for name in ("V1__create_service_schema.sql", "V2__create_product_master_tables.sql"):
        fixture.psql(DB, OWNER, (MIGRATIONS / name).read_text())
    fixture.psql(DB, OWNER, "CREATE TABLE public.flyway_schema_history (version VARCHAR(50));")
    for name in ("V3__create_mutation_records.sql", "V4__create_tax_rates.sql",
                 "V5__create_replication_heartbeats.sql"):
        fixture.psql(DB, OWNER, (MIGRATIONS / name).read_text())


def constraint_count(fixture):
    names = ", ".join(f"'{name}'" for name in CONSTRAINTS)
    return fixture.psql(DB, OWNER, "SELECT count(*) FROM pg_constraint "
                        "JOIN pg_class relation ON relation.oid=conrelid "
                        "JOIN pg_namespace namespace ON namespace.oid=relation.relnamespace "
                        f"WHERE namespace.nspname='product_master' AND conname IN ({names}) "
                        "AND contype='c' AND convalidated;").stdout.strip()


def migrate(fixture, role=OWNER, expected_error=None):
    fixture.check_owner(DB)
    result = fixture.psql(DB, role, "BEGIN;\n" + CC_MIGRATION.read_text() + "\nCOMMIT;",
                          allow_failure=expected_error is not None)
    if expected_error is not None:
        require(result.returncode != 0 and expected_error in result.stderr,
                "Cc migration did not reject expected condition")
        require(constraint_count(fixture) == "0", "Failed migration left validated constraints")


def invalid_preexisting(fixture):
    fixture.psql(DB, OWNER, SUPPORT["seed"](1))
    fixture.psql(DB, APP, "UPDATE product_master.skus SET size='A'||chr(128)||'B',status='RETIRED';")
    snapshot_sql = "SELECT encode(convert_to(size,'UTF8'),'hex'),status FROM product_master.skus;"
    before = fixture.psql(DB, OWNER, snapshot_sql).stdout.strip()
    require(before == "41c28042|RETIRED", "Invalid legacy fixture was not present")
    migrate(fixture, expected_error="skus_size_no_cc")
    require(fixture.psql(DB, OWNER, snapshot_sql).stdout.strip() == before,
            "Failed migration altered the legacy row")
    # Last-table violation must roll back earlier ALTERs, not just reject a row.
    names = ", ".join(f"'{name}'" for name in CONSTRAINTS)
    require(fixture.psql(DB, OWNER, f"SELECT count(*) FROM pg_constraint WHERE conname IN ({names});")
            .stdout.strip() == "0", "Failed migration left invalid or validated constraints")
    print("既存RETIRED行のCc違反でV6全体をrollbackし元値保持: PASS")


def valid_preexisting(fixture):
    migrate(fixture, APP, GUARD_ERROR)
    migrate(fixture, ADMIN, GUARD_ERROR)
    fixture.psql(DB, ADMIN, f"ALTER ROLE {OWNER} REPLICATION;")
    migrate(fixture, OWNER, GUARD_ERROR)
    fixture.psql(DB, ADMIN, f"ALTER ROLE {OWNER} NOREPLICATION;")
    raw = " raw \u00a0\u200d\ufeffe\u0301🛍 "
    fixture.psql(DB, APP, "INSERT INTO product_master.brands VALUES "
                 f"('00000000-0000-4000-8000-000000000070','{raw}','{raw}','ACTIVE',0,now());")
    snapshot_sql = ("SELECT encode(convert_to(code,'UTF8'),'hex'),encode(convert_to(name,'UTF8'),'hex') "
                    "FROM product_master.brands WHERE id='00000000-0000-4000-8000-000000000070';")
    expected = raw.encode("utf-8").hex()
    require(fixture.psql(DB, OWNER, snapshot_sql).stdout.strip() == f"{expected}|{expected}",
            "Valid legacy fixture was not present")
    migrate(fixture)
    require(constraint_count(fixture) == "11", "V6 validated constraint count differs")
    require(fixture.psql(DB, OWNER, snapshot_sql).stdout.strip() == f"{expected}|{expected}",
            "V6 changed valid legacy raw text")
    print("owner guard 3負例、既存有効値保持、11制約追加: PASS")
    matrix = SOURCE / "src/test/resources/sql/product_master_constraints.sql"
    result = fixture.psql(DB, APP, matrix.read_text())
    require("Cc matrix: 4224 rejections, 103 raw-preserving updates" in result.stderr,
            "Cc test coverage evidence missing")
    print("全64非NUL Cc × 11列 × 3位置 × INSERT/UPDATE = 4224拒否、103有効値保持、既存制約回帰: PASS")


def main():
    require(len(sys.argv) == 2 and sys.platform.startswith("linux"),
            "Usage (Linux): python3 verify.py /path/to/postgresql/17/bin")
    for verification in (invalid_preexisting, valid_preexisting):
        fixture = Fixture(Path(sys.argv[1]))
        try:
            fixture.initialize()
            prepare(fixture)
            verification(fixture)
        finally:
            fixture.cleanup()


if __name__ == "__main__":
    main()
