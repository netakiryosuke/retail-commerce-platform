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

export COMPOSE_PROJECT_NAME="product-master-check-$(openssl rand -hex 16)"
[[ "$COMPOSE_PROJECT_NAME" =~ ^product-master-check-[0-9a-f]{32}$ ]]
export PRODUCT_MASTER_PORT=0
export COMPOSE_FILE=compose.yaml
compose=(docker compose -f "$COMPOSE_FILE" -p "$COMPOSE_PROJECT_NAME")
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
PRODUCT_MASTER_PASSWORD=$(openssl rand -hex 24)
PRODUCT_MASTER_OWNER_PASSWORD=$(openssl rand -hex 24)
PRODUCT_MASTER_CLEANUP_PASSWORD=$(openssl rand -hex 24)
export DB_ADMIN_PASSWORD PRODUCT_MASTER_PASSWORD PRODUCT_MASTER_OWNER_PASSWORD PRODUCT_MASTER_CLEANUP_PASSWORD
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
  "${COMPOSE_PROJECT_NAME}-product-master-1"
  "${COMPOSE_PROJECT_NAME}_db_1"
  "${COMPOSE_PROJECT_NAME}_product-master_1"
  "${COMPOSE_PROJECT_NAME}-product-master-migrate-1"
  "${COMPOSE_PROJECT_NAME}_product-master-migrate_1"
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
      elif [[ "$container_name" == *-product-master-migrate-1 || "$container_name" == *_product-master-migrate_1 ]]; then
        expected_service=product-master-migrate
      else
        expected_service=product-master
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
url="http://$("${compose[@]}" port product-master 8080)"
echo '専用DBへの接続と初回マイグレーションが成功し、状態だけを返す'
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
python3 - "$url/actuator/env" <<'PY'
import json
import sys
import uuid
from urllib.error import HTTPError
from urllib.request import urlopen

try:
    with urlopen(sys.argv[1], timeout=10):
        raise SystemExit("環境情報の公開を検出しました")
except HTTPError as error:
    assert error.code == 401
    assert error.headers.get_content_type() == "application/problem+json"
    assert error.headers.get("WWW-Authenticate") == "Bearer"
    assert "no-store" in error.headers.get("Cache-Control", "")
    problem = json.load(error)

assert set(problem) == {"type", "title", "status", "detail", "instance", "code", "correlationId"}
assert problem["type"] == "about:blank" and problem["status"] == 401
assert problem["title"] == "Unauthorized" and problem["code"] == "UNAUTHORIZED"
assert problem["detail"] == "Authentication is required."
instance = uuid.UUID(problem["instance"].removeprefix("urn:uuid:"))
assert problem["instance"] == "urn:uuid:" + str(instance) and instance.version == 4
assert uuid.UUID(problem["correlationId"]).version == 4
PY
test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$("${compose[@]}" ps -q db)")" = 0
check_database() {
  "${compose[@]}" exec -T db sh -c 'PGPASSWORD="$PRODUCT_MASTER_OWNER_PASSWORD" psql -X -h 127.0.0.1 -U product_master_owner -d product_master -Atc "$1"' check "
    SELECT COUNT(*) FROM public.flyway_schema_history
    WHERE ((version = '1' AND script = 'V1__create_service_schema.sql')
        OR (version = '2' AND script = 'V2__create_product_master_tables.sql')
        OR (version = '3' AND script = 'V3__create_mutation_records.sql')
        OR (version = '4' AND script = 'V4__create_tax_rates.sql')
        OR (version = '5' AND script = 'V5__create_replication_heartbeats.sql')
        OR (version = '6' AND script = 'V6__reject_control_characters.sql'))
      AND success AND installed_by = current_user
      AND current_database() = 'product_master' AND current_schema() = 'product_master'
      AND NOT (SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls FROM pg_roles WHERE rolname = current_user)
  " | grep -qx 6
}
check_database
verify_project_ownership
"${compose[@]}" exec -T db sh -c 'PGPASSWORD="$PRODUCT_MASTER_PASSWORD" psql -X -h 127.0.0.1 -v ON_ERROR_STOP=1 -U product_master_app -d product_master' < src/test/resources/sql/mutation_acl_app.sql
"${compose[@]}" exec -T db sh -c 'PGPASSWORD="$PRODUCT_MASTER_OWNER_PASSWORD" psql -X -h 127.0.0.1 -v ON_ERROR_STOP=1 -U product_master_owner -d product_master' < src/test/resources/sql/mutation_acl_owner_seed.sql
"${compose[@]}" exec -T db sh -c 'PGPASSWORD="$PRODUCT_MASTER_CLEANUP_PASSWORD" psql -X -h 127.0.0.1 -v ON_ERROR_STOP=1 -U product_master_cleanup -d product_master' < src/test/resources/sql/mutation_acl_cleanup.sql
"${compose[@]}" exec -T db sh -c 'PGPASSWORD="$PRODUCT_MASTER_OWNER_PASSWORD" psql -X -h 127.0.0.1 -v ON_ERROR_STOP=1 -U product_master_owner -d product_master' < src/test/resources/sql/mutation_acl_owner_verify.sql
echo '商品・SKU・原価・税率の実DB制約を検証する'
"${compose[@]}" exec -T db sh -c 'PGPASSWORD="$PRODUCT_MASTER_PASSWORD" psql -X -h 127.0.0.1 -v ON_ERROR_STOP=1 -U product_master_app -d product_master' \
  < src/test/resources/sql/product_master_constraints.sql
# CIのLinux runnerから隔離Composeネットワークへ接続し、DBをホストへ公開せずJDBCを試験する。
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  db_address=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$("${compose[@]}" ps -q db)")
  [[ "$db_address" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]
  db_marker=$(openssl rand -hex 32)
  [[ "$db_marker" =~ ^[0-9a-f]{64}$ ]]
  # 接続先がこの使い捨てDBであることをJDBC側の各接続で確認するための目印。
  verify_project_ownership
  "${compose[@]}" exec -T db sh -c 'PGPASSWORD="$PRODUCT_MASTER_OWNER_PASSWORD" psql -X -h 127.0.0.1 -v ON_ERROR_STOP=1 -v marker="$1" -U product_master_owner -d product_master' check "$db_marker" <<'SQL'
CREATE TABLE product_master.persistence_test_marker (
    token VARCHAR(64) PRIMARY KEY CHECK (token ~ '^[0-9a-f]{64}$')
);
INSERT INTO product_master.persistence_test_marker (token) VALUES (:'marker');
GRANT SELECT ON TABLE product_master.persistence_test_marker TO product_master_app;
SQL
  PRODUCT_MASTER_JDBC_TEST_URL="jdbc:postgresql://$db_address:5432/product_master" \
    PRODUCT_MASTER_JDBC_TEST_USER=product_master_app \
    PRODUCT_MASTER_JDBC_TEST_PASSWORD="$PRODUCT_MASTER_PASSWORD" \
    PRODUCT_MASTER_JDBC_TEST_MARKER="$db_marker" \
    ./mvnw -B -ntp -Dtest=JdbcProductPersistenceIntegrationTest,JdbcSkuCostRepositoryIntegrationTest,JdbcTaxRateRepositoryIntegrationTest,JdbcProductCategoryRepositoryIntegrationTest,JdbcBrandRepositoryIntegrationTest,ProductPersistenceFixtureIntegrationTest,JdbcMutationRecordStoreIntegrationTest test
fi
"${compose[@]}" restart product-master
"${compose[@]}" up -d --wait --wait-timeout 180
url="http://$("${compose[@]}" port product-master 8080)"
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
check_database
