#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
bin="${PG_BINDIR:-$(pg_config --bindir)}"
for executable in initdb pg_ctl psql; do
  test -x "$bin/$executable"
done
fixture=$(mktemp -d /tmp/ec-operation-v6.XXXXXXXX)
chmod 700 "$fixture"
cleanup() {
  if [[ "$fixture" =~ ^/tmp/ec-operation-v6\.[a-zA-Z0-9]+$ && -O "$fixture" && -d "$fixture" && ! -L "$fixture" ]]; then
    if [[ -f "$fixture/data/postmaster.pid" ]]; then
      "$bin/pg_ctl" -D "$fixture/data" -m fast -w stop || return 1
    fi
    rm -rf -- "$fixture"
  fi
}
trap cleanup EXIT
mkdir "$fixture/socket"
"$bin/initdb" -D "$fixture/data" --username=ec_fixture --auth-local=trust --auth-host=reject --no-locale > "$fixture/init.log"
"$bin/pg_ctl" -D "$fixture/data" -l "$fixture/server.log" -o "-k $fixture/socket -c listen_addresses='' -p 5432" -w start
sql=("$bin/psql" -X -v ON_ERROR_STOP=1 -h "$fixture/socket" -p 5432 -U ec_fixture -d postgres)
"${sql[@]}" -Atc "SELECT current_user = 'ec_fixture' AND current_database() = 'postgres' AND inet_server_addr() IS NULL AND current_setting('data_directory') = '$fixture/data'" | grep -qx t
migration=src/main/resources/db/migration
for v in 1 2 3 4 5; do
  files=("$migration"/V"${v}"__*.sql)
  [[ ${#files[@]} == 1 && -f "${files[0]}" ]]
  "${sql[@]}" -1 -f "${files[0]}"
done
"${sql[@]}" <<'SQL'
INSERT INTO ec.carts (id, owner_member_id, version, created_at, updated_at, state)
VALUES ('018f0000-0000-7000-8000-000000000101', '018f0000-0000-7000-8000-000000000102', 2, now(), now(), 'CLAIMED');
INSERT INTO ec.member_trade_gates (member_id, state, version)
VALUES ('018f0000-0000-7000-8000-000000000102', 'ACTIVE', 3);
INSERT INTO ec.checkouts (id, cart_id, member_id, cart_version, state, requested_points, created_at, version)
VALUES ('018f0000-0000-7000-8000-000000000103', '018f0000-0000-7000-8000-000000000101',
        '018f0000-0000-7000-8000-000000000102', 2, 'REQUESTING', 0, now(), 4);
INSERT INTO ec.ec_products (id, master_product_id, title, description, status, version)
VALUES ('018f0000-0000-7000-8000-000000000104', '018f0000-0000-7000-8000-000000000105', 'fixture', 'fixture', 'DRAFT', 5);
SQL
baseline_query="SELECT (SELECT version FROM ec.carts), (SELECT version FROM ec.member_trade_gates), (SELECT version FROM ec.checkouts), (SELECT version FROM ec.ec_products)"
baseline=$("${sql[@]}" -Atc "$baseline_query")
[[ "$baseline" == '2|3|4|5' ]]
{
  echo 'BEGIN;'
  cat "$migration/V6__create_operation_result_tables.sql"
  echo 'ROLLBACK;'
} | "${sql[@]}"
"${sql[@]}" -Atc "SELECT to_regclass('ec.ec_operations') IS NULL AND to_regclass('ec.recovery_replays') IS NULL" | grep -qx t
[[ "$("${sql[@]}" -Atc "$baseline_query")" == "$baseline" ]]
"${sql[@]}" -1 -f "$migration/V6__create_operation_result_tables.sql"
[[ "$("${sql[@]}" -Atc "$baseline_query")" == "$baseline" ]]
"${sql[@]}" <<'SQL'
BEGIN;
DO $fixture$
DECLARE
    first_operation UUID := '018f0000-0000-7000-8000-000000000201';
    second_operation UUID := '018f0000-0000-7000-8000-000000000202';
    first_replay UUID := '018f0000-0000-7000-8000-000000000203';
    second_replay UUID := '018f0000-0000-7000-8000-000000000204';
    existing_checkout UUID := '018f0000-0000-7000-8000-000000000103';
BEGIN
    INSERT INTO ec.ec_operations (id, client_scope, operation, idem_key_hash, input_digest, external_idempotency_key,
        checkout_id, kind, state, next_attempt_at, attempt_count, version)
    VALUES (first_operation, 'fixture', 'RESERVE', repeat('a', 64), repeat('b', 64), 'external-1',
        existing_checkout, 'RESERVE', 'UNKNOWN', now(), 1, 0),
       (second_operation, 'fixture-other', 'RESERVE', repeat('a', 64), repeat('b', 64), 'external-2',
        existing_checkout, 'RESERVE', 'PENDING', now(), 0, 0);
    BEGIN
        UPDATE ec.ec_operations SET client_scope = 'fixture' WHERE id = second_operation;
        RAISE EXCEPTION '同一主体・操作・キーの重複を許可した';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.ec_operations SET checkout_id = first_operation WHERE id = second_operation;
        RAISE EXCEPTION '存在しないCheckout参照を許可した';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.ec_operations SET order_id = first_operation WHERE id = second_operation;
        RAISE EXCEPTION '存在しないOrder参照を許可した';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.ec_operations SET state = 'INVALID' WHERE id = second_operation;
        RAISE EXCEPTION '未定義操作状態を許可した';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.ec_operations SET lease_id = first_operation WHERE id = second_operation;
        RAISE EXCEPTION '片側だけの処理権を許可した';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.ec_operations SET attempt_count = -1 WHERE id = second_operation;
        RAISE EXCEPTION '負の試行回数を許可した';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.ec_operations SET version = 9007199254740992 WHERE id = second_operation;
        RAISE EXCEPTION '上限超過版を許可した';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    UPDATE ec.ec_operations SET verified_case_reference = 'case-fixture', version = 1 WHERE id = first_operation;
    BEGIN
        UPDATE ec.ec_operations SET verified_case_reference = 'case-fixture' WHERE id = second_operation;
        RAISE EXCEPTION '他操作へのケース参照重複を許可した';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO ec.recovery_replays VALUES (first_replay, first_operation, 'fixture-actor', 'wrong-case',
            'RECOVER', 'request-1', 'ACCEPTED', now(), now());
        RAISE EXCEPTION '元操作と不一致のケース参照を許可した';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    INSERT INTO ec.recovery_replays VALUES (first_replay, first_operation, 'fixture-actor', 'case-fixture',
        'RECOVER', 'request-1', 'ACCEPTED', now(), now());
    BEGIN
        INSERT INTO ec.recovery_replays VALUES (second_replay, first_operation, 'fixture-actor', 'case-fixture',
            'RECOVER', 'request-1', 'ACCEPTED', now(), now());
        RAISE EXCEPTION '再試行要求キーの重複を許可した';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.recovery_replays SET state = 'UNKNOWN' WHERE replay_id = first_replay;
        RAISE EXCEPTION '未定義再試行状態を許可した';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE ec.ec_operations SET verified_case_reference = 'other-case' WHERE id = first_operation;
        RAISE EXCEPTION '監査済みケース参照の差替えを許可した';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    IF NOT EXISTS (SELECT 1 FROM ec.ec_operations WHERE id = first_operation
        AND state = 'UNKNOWN' AND external_idempotency_key = 'external-1' AND version = 1) THEN
        RAISE EXCEPTION '既存の操作結果・キー・版を保持していない';
    END IF;
END
$fixture$;
ROLLBACK;
SQL
"${sql[@]}" -Atc "SELECT NOT EXISTS (SELECT 1 FROM ec.ec_operations) AND NOT EXISTS (SELECT 1 FROM ec.recovery_replays)" | grep -qx t
[[ "$("${sql[@]}" -Atc "$baseline_query")" == "$baseline" ]]
echo 'V1–V5からV6へのforward・DDL rollback・制約否定・業務行rollbackを確認した'
