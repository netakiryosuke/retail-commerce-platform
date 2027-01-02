#!/usr/bin/env bash
set -euo pipefail
trap 'echo "失敗行 $LINENO" >&2' ERR
cd "$(dirname "$0")"
echo 'Flyway と OpenAPI の実ファイルが Harness の検査対象と一致する'
python3 - <<'PY'
from pathlib import Path
from xml.etree import ElementTree

pom = ElementTree.parse("pom.xml")
for name, directory, pattern in [
    ("migrations", Path("src/main/resources/db/migration"), "*.sql"),
    ("openapi", Path("src/main/openapi"), "*"),
]:
    if name == "openapi" and not directory.exists():
        continue
    files = {path for path in directory.rglob(pattern) if path.is_file()}
    execution = pom.find(f".//{{*}}execution[{{*}}id='{name}']")
    if execution is None or "check-resources" not in [goal.text for goal in execution.findall("{*}goals/{*}goal")]:
        raise SystemExit(f"{name} の check-resources がありません")
    configured = {Path(item.text.strip()) for item in execution.findall("{*}configuration/{*}files/{*}file")}
    if not files or files != configured:
        raise SystemExit(f"{name} の検査対象を確認してください: {sorted(files ^ configured)}")
PY

export COMPOSE_PROJECT_NAME="point-check-$(openssl rand -hex 16)"
[[ "$COMPOSE_PROJECT_NAME" =~ ^point-check-[0-9a-f]{32}$ ]]
export POINT_PORT=0
export COMPOSE_FILE=compose.yaml
compose=(docker compose -f "$COMPOSE_FILE" -p "$COMPOSE_PROJECT_NAME")
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
POINT_PASSWORD=$(openssl rand -hex 24)
export DB_ADMIN_PASSWORD POINT_PASSWORD
"${compose[@]}" config --quiet
# 同名の未ラベルvolume/networkもComposeが採用するため、ラベルと実名の両方を確認する。
project_label="com.docker.compose.project=$COMPOSE_PROJECT_NAME"
volume_name="${COMPOSE_PROJECT_NAME}_data"
network_name="${COMPOSE_PROJECT_NAME}_default"
container_names() {
  docker ps -a --format '{{.Names}}'
}
expected_container_names=(
  "${COMPOSE_PROJECT_NAME}-db-1"
  "${COMPOSE_PROJECT_NAME}-point-1"
  "${COMPOSE_PROJECT_NAME}_db_1"
  "${COMPOSE_PROJECT_NAME}_point_1"
)
assert_project_empty() {
  local existing_containers existing_volumes existing_networks existing_container_names existing_volume_names existing_network_names container_name
  existing_containers=$(docker ps -aq --filter "label=$project_label")
  existing_volumes=$(docker volume ls -q --filter "label=$project_label")
  existing_networks=$(docker network ls -q --filter "label=$project_label")
  existing_container_names=$(container_names)
  existing_volume_names=$(docker volume ls --format '{{.Name}}')
  existing_network_names=$(docker network ls --format '{{.Name}}')
  if [[ -n "$existing_containers$existing_volumes$existing_networks" ]] ||
     grep -Fxq "$volume_name" <<< "$existing_volume_names" ||
     grep -Fxq "$network_name" <<< "$existing_network_names"; then
    echo '既存Composeリソースとの衝突を検出したため中止します。' >&2
    exit 1
  fi
  for container_name in "${expected_container_names[@]}"; do
    if grep -Fxq "$container_name" <<< "$existing_container_names"; then
      echo '既存Composeコンテナとの衝突を検出したため中止します。' >&2
      exit 1
    fi
  done
}
assert_project_empty

# 起動後と破棄前の双方で、実名が存在する場合はこのprojectの所有ラベルを要求する。
verify_project_ownership() {
  local names labels container_name expected_service
  names=$(docker volume ls --format '{{.Name}}') || return 1
  if grep -Fxq "$volume_name" <<< "$names"; then
    labels=$(docker volume inspect -f '{{index .Labels "com.docker.compose.project"}}:{{index .Labels "com.docker.compose.volume"}}' "$volume_name") || return 1
    [[ "$labels" == "$COMPOSE_PROJECT_NAME:data" ]] || return 1
  fi
  names=$(docker network ls --format '{{.Name}}') || return 1
  if grep -Fxq "$network_name" <<< "$names"; then
    labels=$(docker network inspect -f '{{index .Labels "com.docker.compose.project"}}:{{index .Labels "com.docker.compose.network"}}' "$network_name") || return 1
    [[ "$labels" == "$COMPOSE_PROJECT_NAME:default" ]] || return 1
  fi
  names=$(container_names) || return 1
  for container_name in "${expected_container_names[@]}"; do
    if grep -Fxq "$container_name" <<< "$names"; then
      if [[ "$container_name" == *-db-1 || "$container_name" == *_db_1 ]]; then
        expected_service=db
      else
        expected_service=point
      fi
      labels=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}:{{index .Config.Labels "com.docker.compose.service"}}' "$container_name") || return 1
      [[ "$labels" == "$COMPOSE_PROJECT_NAME:$expected_service" ]] || return 1
    fi
  done
}
cleanup() {
  if ! verify_project_ownership; then
    echo 'Compose所有ラベルを確認できないため、破棄を中止します。' >&2
    exit 1
  fi
  "${compose[@]}" down -v
}
trap cleanup EXIT
# 新規使い捨てDBで旧migrationと実V5を一つのrollback専用TX内に適用し、既存データを検証する。
"${compose[@]}" up -d --wait --wait-timeout 180 db
verify_project_ownership
migration_dir=src/main/resources/db/migration
v5_fixture() {
  local damage_sql=${1:-} replay_marker=${2:-}
  if [[ -n "$replay_marker" && ( ! "$replay_marker" =~ ^[0-9a-f]{64}$ || -n "$damage_sql" ) ]]; then
    echo '移行再生fixtureの条件が不正です。' >&2
    return 1
  fi
  {
    cat <<'SQL'
BEGIN;
DO $migration_fixture_guard$
BEGIN
    IF (current_user = 'point_app' AND current_database() = 'point'
        AND inet_server_addr() = CAST('127.0.0.1' AS inet) AND inet_server_port() = 5432
        AND to_regnamespace('point') IS NULL AND to_regclass('public.flyway_schema_history') IS NULL
        AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user AND
            (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))) IS NOT TRUE THEN
        RAISE EXCEPTION 'Disposable migration fixture identity not verified';
    END IF;
END;
$migration_fixture_guard$;
SQL
    cat "$migration_dir"/V[1-4]__*.sql src/test/resources/db/point_v4_replay_seed.sql
    printf '%s\n' "$damage_sql"
    cat "$migration_dir/V5__add_point_operation_replay_evidence.sql"
    if [[ -n "$replay_marker" ]]; then
      cat <<'SQL'
CREATE TABLE point.persistence_test_marker (
    token VARCHAR(64) PRIMARY KEY CHECK (token ~ '^[0-9a-f]{64}$')
);
INSERT INTO point.persistence_test_marker (token) VALUES (:'marker');
SET CONSTRAINTS ALL IMMEDIATE;
COMMIT;
SQL
    else
      cat src/test/resources/db/point_v5_replay_assertions.sql
      echo 'ROLLBACK;'
    fi
  } | "${compose[@]}" exec -T db sh -c 'PGPASSWORD="$POINT_PASSWORD" psql -X -q -h 127.0.0.1 -v ON_ERROR_STOP=1 -v VERBOSITY=verbose -v marker="$1" -U point_app -d point' fixture "$replay_marker"
}
echo 'V4の保存済みデータをV5へ前方移行し、時刻・対象・既存全行を検証する'
v5_fixture
reject_v5_fixture() {
  local damage_sql=$1 output
  if output=$(v5_fixture "$damage_sql" 2>&1); then
    echo '不正なV4履歴がV5へ移行されました。' >&2
    exit 1
  fi
  if [[ "$output" != *'23514'* || "$output" != *'point_operations_replay_evidence_check'* ]]; then
    echo '意図した移行制約以外で失敗しました。' >&2
    exit 1
  fi
}
reject_v5_fixture "UPDATE point.point_transactions SET sequence = 2 WHERE operation_key = 'reserve';"
reject_v5_fixture "DELETE FROM point.point_reservation_principal_changes WHERE transaction_id = '00000000-0000-0000-0000-000000000009';"
reject_v5_fixture "UPDATE point.point_operations SET completed_at = '2026-01-01 00:00:00+00' WHERE operation_key = 'earn';"
reject_v5_fixture "UPDATE point.point_operations SET kind = 'OrderAccepted' WHERE operation_key = 'earn';"
reject_v5_fixture "DELETE FROM point.point_reservation_principal_changes WHERE transaction_id = '00000000-0000-0000-0000-000000000010';"
reject_v5_fixture "UPDATE point.point_transactions SET resulting_balance = 71 WHERE operation_key = 'revoke';"
reject_v5_fixture "UPDATE point.point_reservation_principal_changes SET resulting_principal = 69 WHERE transaction_id = '00000000-0000-0000-0000-000000000010';"
reject_v5_fixture "UPDATE point.point_accounts SET balance = 71 WHERE member_id = '00000000-0000-0000-0000-000000000001';"
reject_v5_fixture "UPDATE point.point_operations SET account_version_before = 1 WHERE operation_key = 'revoke';"
reject_v5_fixture "UPDATE point.point_transactions SET epoch = NULL WHERE operation_key = 'revoke';"
reject_v5_fixture "UPDATE point.point_transactions SET epoch = NULL WHERE operation_key = 'closed-epoch-revoke' AND kind = 'REVOKE';"
reject_v5_fixture "UPDATE point.point_transactions SET epoch = 1 WHERE operation_key = 'new-epoch-revoke';"
reject_v5_fixture "UPDATE point.point_transactions SET occurred_at = '2030-01-01 00:00:00+00' WHERE operation_key = 'new-epoch-revoke'; UPDATE point.point_operations SET completed_at = '2030-01-01 00:00:05+00' WHERE operation_key = 'new-epoch-revoke';"
reject_v5_fixture "UPDATE point.point_transactions SET occurred_at = '2028-01-01 14:59:59.999999+00' WHERE operation_key = 'closed-epoch-revoke'; UPDATE point.point_operations SET completed_at = '2028-01-01 15:00:04.999999+00' WHERE operation_key = 'closed-epoch-revoke';"
reject_v5_fixture "UPDATE point.point_transactions SET occurred_at = '2029-02-27 14:00:00+00' WHERE operation_key = 'leap-same-day-extension'; UPDATE point.point_operations SET completed_at = '2029-02-27 14:00:05+00' WHERE operation_key = 'leap-same-day-extension';"
reject_v5_fixture "UPDATE point.point_transactions SET occurred_at = '2026-12-31 23:59:59.999999+00' WHERE operation_key = 'reserve'; UPDATE point.point_reservations SET reserved_at = '2026-12-31 23:59:59.999999+00' WHERE reservation_key = 'reservation-key'; UPDATE point.point_operations SET completed_at = '2027-01-01 00:00:04.999999+00' WHERE operation_key = 'reserve';"
reject_v5_fixture "UPDATE point.point_reservation_principal_changes SET reservation_id = '00000000-0000-7000-8000-000000000052' WHERE transaction_id = '00000000-0000-7000-8000-000000000123'; UPDATE point.point_reservations SET protected_principal = 30, version = 1 WHERE id = '00000000-0000-7000-8000-000000000052'; UPDATE point.point_reservations SET protected_principal = 40, version = 0 WHERE id = '00000000-0000-7000-8000-000000000053';"
reject_v5_fixture "UPDATE point.point_reservation_principal_changes SET reservation_id = '00000000-0000-7000-8000-000000000055' WHERE transaction_id = '00000000-0000-7000-8000-000000000127'; UPDATE point.point_reservation_principal_changes SET principal_delta = CASE WHEN reservation_id = '00000000-0000-7000-8000-000000000054' THEN -20 ELSE -10 END, resulting_principal = CASE WHEN reservation_id = '00000000-0000-7000-8000-000000000054' THEN 20 ELSE 0 END WHERE transaction_id = '00000000-0000-7000-8000-000000000128'; UPDATE point.point_reservation_principal_changes SET reservation_id = '00000000-0000-7000-8000-000000000054' WHERE transaction_id = '00000000-0000-7000-8000-000000000130';"
reject_v5_fixture "INSERT INTO point.point_reservations (id, member_id, reservation_key, checkout_id, attempt_id, order_id, amount, protected_principal, reserved_at, epoch, state, version) SELECT '00000000-0000-4000-8000-000000000005', member_id, reservation_key || '-v4', '00000000-0000-0000-0000-000000000091', '00000000-0000-0000-0000-000000000092', order_id, amount, protected_principal, reserved_at, epoch, state, version FROM point.point_reservations WHERE id = '00000000-0000-7000-8000-000000000005'; UPDATE point.point_reservation_principal_changes SET reservation_id = '00000000-0000-4000-8000-000000000005' WHERE reservation_id = '00000000-0000-7000-8000-000000000005'; DELETE FROM point.point_reservations WHERE id = '00000000-0000-7000-8000-000000000005';"
reject_v5_fixture "INSERT INTO point.point_reservations (id, member_id, reservation_key, checkout_id, attempt_id, order_id, amount, protected_principal, reserved_at, epoch, state, version) SELECT '00000000-0000-7000-0000-000000000005', member_id, reservation_key || '-variant', '00000000-0000-0000-0000-000000000091', '00000000-0000-0000-0000-000000000092', order_id, amount, protected_principal, reserved_at, epoch, state, version FROM point.point_reservations WHERE id = '00000000-0000-7000-8000-000000000005'; UPDATE point.point_reservation_principal_changes SET reservation_id = '00000000-0000-7000-0000-000000000005' WHERE reservation_id = '00000000-0000-7000-8000-000000000005'; DELETE FROM point.point_reservations WHERE id = '00000000-0000-7000-8000-000000000005';"
# 実際に移行した保存値を既存Repositoryで再生できることを確認してから、専用fixtureを破棄する。
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  verify_project_ownership
  replay_address=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$("${compose[@]}" ps -q db)")
  [[ "$replay_address" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]
  replay_marker=$(openssl rand -hex 32)
  [[ "$replay_marker" =~ ^[0-9a-f]{64}$ ]]
  v5_fixture "" "$replay_marker"
  POINT_JDBC_TEST_URL="jdbc:postgresql://$replay_address:5432/point" \
    POINT_JDBC_TEST_USER=point_app \
    POINT_JDBC_TEST_PASSWORD="$POINT_PASSWORD" \
    POINT_JDBC_TEST_MARKER="$replay_marker" \
    POINT_V5_MIGRATION_REPLAY=true \
    ./mvnw -B -ntp -Dtest=PointOperationMigrationReplayIntegrationTest test
  cleanup
  assert_project_empty
fi
"${compose[@]}" up -d --wait --wait-timeout 180
verify_project_ownership
url="http://$("${compose[@]}" port point 8080)"
echo '専用DBへの接続と初回マイグレーションが成功し、状態だけを返す'
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
test "$(curl -sS -o /dev/null -w '%{http_code}' "$url/actuator/env")" = 404
test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$("${compose[@]}" ps -q db)")" = 0
check_database() {
  "${compose[@]}" exec -T db sh -c 'PGPASSWORD="$POINT_PASSWORD" psql -h 127.0.0.1 -U point_app -d point -Atc "$1"' check "
    SELECT COUNT(*) FROM public.flyway_schema_history
    WHERE ((version = '1' AND script = 'V1__create_service_schema.sql')
        OR (version = '2' AND script = 'V2__create_point_account_ledger.sql')
        OR (version = '3' AND script = 'V3__create_point_reservations.sql')
        OR (version = '4' AND script = 'V4__create_earn_rules.sql')
                 OR (version = '5' AND script = 'V5__add_point_operation_replay_evidence.sql'))
      AND success AND installed_by = current_user
      AND current_database() = 'point' AND current_schema() = 'point'
      AND NOT (SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls FROM pg_roles WHERE rolname = current_user)
  " | grep -qx 5
}
check_database
# CIのLinux runnerから隔離Composeネットワークへ接続し、DBをホストへ公開せずJDBCを試験する。
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  db_address=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$("${compose[@]}" ps -q db)")
  [[ "$db_address" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]
  db_marker=$(openssl rand -hex 32)
  [[ "$db_marker" =~ ^[0-9a-f]{64}$ ]]
  # 接続先がこの使い捨てDBであることをJDBC側の各接続で確認するための目印。
  verify_project_ownership
  "${compose[@]}" exec -T db sh -c 'PGPASSWORD="$POINT_PASSWORD" psql -X -q -h 127.0.0.1 -v ON_ERROR_STOP=1 -v marker="$1" -U point_app -d point' check "$db_marker" <<'SQL'
BEGIN;
DO $point_fixture_guard$
BEGIN
    IF (
        current_user = 'point_app' AND current_database() = 'point' AND current_schema() = 'point'
        AND inet_server_addr() = CAST('127.0.0.1' AS inet) AND inet_server_port() = 5432
        AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user AND
            (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
        AND (SELECT COUNT(*) FROM public.flyway_schema_history
             WHERE ((version = '1' AND script = 'V1__create_service_schema.sql')
                 OR (version = '2' AND script = 'V2__create_point_account_ledger.sql')
                 OR (version = '3' AND script = 'V3__create_point_reservations.sql')
                 OR (version = '4' AND script = 'V4__create_earn_rules.sql')
                 OR (version = '5' AND script = 'V5__add_point_operation_replay_evidence.sql'))
             AND success AND installed_by = current_user) = 5
    ) IS NOT TRUE THEN
        RAISE EXCEPTION 'Disposable point fixture identity not verified';
    END IF;
END;
$point_fixture_guard$;
CREATE TABLE point.persistence_test_marker (
    token VARCHAR(64) PRIMARY KEY CHECK (token ~ '^[0-9a-f]{64}$')
);
INSERT INTO point.persistence_test_marker (token) VALUES (:'marker');
COMMIT;
SQL
  POINT_JDBC_TEST_URL="jdbc:postgresql://$db_address:5432/point" \
    POINT_JDBC_TEST_USER=point_app \
    POINT_JDBC_TEST_PASSWORD="$POINT_PASSWORD" \
    POINT_JDBC_TEST_MARKER="$db_marker" \
    ./mvnw -B -ntp -Dtest=JdbcPointTransactionRepositoryIntegrationTest,JdbcPointReservationLookupIntegrationTest,JdbcPointMutationRepositoryIntegrationTest,PointReservationSchemaIntegrationTest,JdbcHeldPointAccountRepositoryIntegrationTest,EarnRuleSchemaIntegrationTest,JdbcEarnRuleRepositoryIntegrationTest test
  python3 - <<'PYTEST'
from xml.etree import ElementTree

reports = {
    "JdbcPointReservationLookupIntegrationTest": 2,
    "JdbcEarnRuleRepositoryIntegrationTest": 5,
}
for name, expected in reports.items():
    report = f"target/surefire-reports/TEST-com.netakiryosuke.point.infrastructure.repository.{name}.xml"
    suite = ElementTree.parse(report).getroot()
    assert int(suite.attrib["tests"]) == expected and len(suite.findall("testcase")) == expected
    assert all(suite.attrib.get(key, "0") == "0" for key in ("failures", "errors", "skipped"))
report = "target/surefire-reports/TEST-com.netakiryosuke.point.infrastructure.repository.JdbcPointMutationRepositoryIntegrationTest.xml"
suite = ElementTree.parse(report).getroot()
for name in ("persistsAdjustmentProvenance", "rejectsAdjustmentCorruptionAndRollsBack"):
    matches = [case for case in suite.findall("testcase") if case.attrib["name"] == name]
    assert len(matches) == 1 and not any(matches[0].find(key) is not None for key in ("failure", "error", "skipped"))
PYTEST
fi
test "$(docker inspect -f '{{with index .HostConfig.PortBindings "8080/tcp"}}{{(index . 0).HostIp}}{{end}}' "$("${compose[@]}" ps -q point)")" = 127.0.0.1
echo 'DB停止時は503になり、DBのみ再起動してアプリを再起動せず復旧する'
application_container=$("${compose[@]}" ps -q point)
application_started=$(docker inspect -f '{{.State.StartedAt}}' "$application_container")
wait_for_health() {
  local expected_code=$1 expected_body=$2
  local response_file status
  response_file=$(mktemp)
  for attempt in {1..6}; do
    status=$(curl -sS --max-time 35 -o "$response_file" -w '%{http_code}' "$url/actuator/health" || true)
    if [[ "$status" == "$expected_code" ]] && [[ "$(cat "$response_file")" == "$expected_body" ]]; then
      rm -f "$response_file"
      return 0
    fi
    sleep 2
  done
  rm -f "$response_file"
  return 1
}
"${compose[@]}" stop db
wait_for_health 503 '{"status":"DOWN"}'
"${compose[@]}" start db
wait_for_health 200 '{"status":"UP"}'
test "$("${compose[@]}" ps -q point)" = "$application_container"
test "$(docker inspect -f '{{.State.StartedAt}}' "$application_container")" = "$application_started"
check_database
"${compose[@]}" restart point
"${compose[@]}" up -d --wait --wait-timeout 180
url="http://$("${compose[@]}" port point 8080)"
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
check_database
