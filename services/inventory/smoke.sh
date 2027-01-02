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

export COMPOSE_PROJECT_NAME="inventory-check-$(openssl rand -hex 16)"
[[ "$COMPOSE_PROJECT_NAME" =~ ^inventory-check-[0-9a-f]{32}$ ]]
export INVENTORY_PORT=0
compose=(docker compose -f compose.yaml -p "$COMPOSE_PROJECT_NAME")
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
INVENTORY_PASSWORD=$(openssl rand -hex 24)
export DB_ADMIN_PASSWORD INVENTORY_PASSWORD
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
  "${COMPOSE_PROJECT_NAME}-inventory-1"
  "${COMPOSE_PROJECT_NAME}_db_1"
  "${COMPOSE_PROJECT_NAME}_inventory_1"
)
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

# 起動後と破棄前の双方で、実名が存在する場合はこのprojectの所有ラベルを要求する。
verify_project_ownership() {
  local names labels container_name expected_service project_names
  project_names=$(docker volume ls --filter "label=$project_label" --format '{{.Name}}') || return 1
  [[ -z "$project_names" || "$project_names" == "$volume_name" ]] || return 1
  project_names=$(docker network ls --filter "label=$project_label" --format '{{.Name}}') || return 1
  [[ -z "$project_names" || "$project_names" == "$network_name" ]] || return 1
  project_names=$(docker ps -a --filter "label=$project_label" --format '{{.Names}}') || return 1
  while IFS= read -r container_name; do
    [[ -z "$container_name" ]] && continue
    printf '%s\n' "${expected_container_names[@]}" | grep -Fxq "$container_name" || return 1
  done <<< "$project_names"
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
        expected_service=inventory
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
"${compose[@]}" up -d --wait --wait-timeout 180
verify_project_ownership
url="http://$("${compose[@]}" port inventory 8080)"
echo '専用DBへの接続と初回マイグレーションが成功し、状態だけを返す'
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
test "$(curl -sS -o /dev/null -w '%{http_code}' "$url/actuator/env")" = 401
test "$(curl -sS -o /dev/null -w '%{http_code}' "$url/inventories")" = 401
test "$(curl -sS -o /dev/null -w '%{http_code}' -H 'Authorization: Bearer fixture-token' "$url/inventories")" = 401
test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$("${compose[@]}" ps -q db)")" = 0
check_database() {
  "${compose[@]}" exec -T db psql -X -v ON_ERROR_STOP=1 -U inventory_app -d inventory -Atc "
    SELECT COUNT(*) FROM public.flyway_schema_history
    WHERE ((version = '1' AND script = 'V1__create_service_schema.sql')
        OR (version = '2' AND script = 'V2__create_inventory_balance_tables.sql')
        OR (version = '3' AND script = 'V3__create_inventory_reservation_tables.sql')
        OR (version = '4' AND script = 'V4__create_inventory_shipment_tables.sql')
        OR (version = '5' AND script = 'V5__create_inventory_reservation_operation_tables.sql'))
      AND success AND installed_by = current_user
      AND current_database() = 'inventory' AND current_schema() = 'inventory'
      AND NOT (SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls FROM pg_roles WHERE rolname = current_user)
  " | grep -qx 5
}
check_database
verify_project_ownership
db_container=$("${compose[@]}" ps -q db)
[[ "$db_container" =~ ^[0-9a-f]{64}$ ]]
test "$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}:{{index .Config.Labels "com.docker.compose.service"}}' "$db_container")" = "$COMPOSE_PROJECT_NAME:db"
test "$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/var/lib/postgresql/data"}}{{.Type}}:{{.Name}}{{end}}{{end}}' "$db_container")" = "volume:$volume_name"
test "$(docker inspect -f '{{range $name, $network := .NetworkSettings.Networks}}{{$name}}{{end}}' "$db_container")" = "$network_name"
db_address=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$db_container")
python3 - "$db_address" <<'PY'
import ipaddress
import sys

try:
    address = ipaddress.IPv4Address(sys.argv[1])
except ipaddress.AddressValueError:
    raise SystemExit("専用Compose DBのIPv4アドレスを確認できません")
if str(address) != sys.argv[1] or not any(address in ipaddress.IPv4Network(network) for network in (
    "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",
)):
    raise SystemExit("専用Compose DBのプライベートIPv4アドレスを確認できません")
PY
fixture_marker=$(openssl rand -hex 32)
[[ "$fixture_marker" =~ ^[0-9a-f]{64}$ ]]
fixture_name="inventory-it-$(openssl rand -hex 16)"
[[ "$fixture_name" =~ ^inventory-it-[0-9a-f]{32}$ ]]
fixture_psql() {
  "${compose[@]}" exec -T db sh -ec 'PGPASSWORD="$INVENTORY_PASSWORD" PGAPPNAME="$3" exec psql -X -q -v ON_ERROR_STOP=1 -h "$1" -U inventory_app -d inventory -v "fixture_address=$1" -v "fixture_marker=$2" -v "fixture_name=$3"' sh "$db_address" "$fixture_marker" "$fixture_name"
}

# 新規専用DBの同じ物理接続内で確認した場合だけ目印を作成する。
fixture_psql <<'SQL'
BEGIN;
SELECT current_database() = 'inventory' AND current_user = 'inventory_app'
    AND session_user = 'inventory_app' AND current_schema() = 'inventory'
    AND current_setting('application_name') = :'fixture_name'
    AND inet_server_addr() = CAST(:'fixture_address' AS inet) AND inet_server_port() = 5432
    AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user
        AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
    AND (SELECT COUNT(*) FROM public.flyway_schema_history) = 5
    AND (SELECT COUNT(*) FROM public.flyway_schema_history WHERE success AND installed_by = current_user
        AND ((version = '1' AND script = 'V1__create_service_schema.sql')
            OR (version = '2' AND script = 'V2__create_inventory_balance_tables.sql')
            OR (version = '3' AND script = 'V3__create_inventory_reservation_tables.sql')
            OR (version = '4' AND script = 'V4__create_inventory_shipment_tables.sql')
            OR (version = '5' AND script = 'V5__create_inventory_reservation_operation_tables.sql'))) = 5
    AND to_regclass('inventory.inventory_ci_fixture_guard') IS NULL
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_balances)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_adjustments)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_reservations)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_reservation_lines)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_shipments)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_shipment_lines)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_reservation_extensions)
    AND NOT EXISTS (SELECT 1 FROM inventory.inventory_operations) AS fixture_verified
\gset
\if :fixture_verified
CREATE TABLE inventory.inventory_ci_fixture_guard (
    marker VARCHAR(64) PRIMARY KEY CHECK (marker ~ '^[0-9a-f]{64}$')
);
INSERT INTO inventory.inventory_ci_fixture_guard (marker) VALUES (:'fixture_marker');
\else
SELECT 1 / 0;
\endif
COMMIT;
SQL
echo '在庫残高と調整履歴の実DB制約を検証する'
fixture_psql < src/test/resources/sql/inventory_balance_constraints.sql
echo '在庫予約と明細の実DB制約を検証する'
fixture_psql < src/test/resources/sql/inventory_reservation_constraints.sql
echo '在庫出荷と明細の実DB制約を検証する'
fixture_psql < src/test/resources/sql/inventory_shipment_constraints.sql
echo '在庫予約延長と永続操作記録の実DB制約を検証する'
fixture_psql < src/test/resources/sql/inventory_reservation_operation_constraints.sql

# Linux CI runnerから限定のCompose IPv4へ接続する。DBのホスト公開は行わない。
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  INVENTORY_JDBC_TEST_ISOLATED=true \
    INVENTORY_JDBC_TEST_URL="jdbc:postgresql://$db_address:5432/inventory" \
    INVENTORY_JDBC_TEST_USER=inventory_app \
    INVENTORY_JDBC_TEST_PASSWORD="$INVENTORY_PASSWORD" \
    INVENTORY_JDBC_TEST_MARKER="$fixture_marker" \
    ./mvnw -B -ntp -Dtest=JdbcInventoryAdjustmentRepositoryIntegrationTest,JdbcInventoryRepositoryIntegrationTest,JdbcInventoryReservationRepositoryIntegrationTest,GuardedInventoryFixtureDataSourceTest test
fi
verify_project_ownership
"${compose[@]}" restart inventory
"${compose[@]}" up -d --wait --wait-timeout 180
url="http://$("${compose[@]}" port inventory 8080)"
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
check_database
