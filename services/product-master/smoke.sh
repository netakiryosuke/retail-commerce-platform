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
export PRODUCT_MASTER_PORT=0
export COMPOSE_FILE=compose.yaml
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
PRODUCT_MASTER_PASSWORD=$(openssl rand -hex 24)
export DB_ADMIN_PASSWORD PRODUCT_MASTER_PASSWORD
docker compose config --quiet
# 既存Composeプロジェクトを検証用の削除対象にしない。
project_label="com.docker.compose.project=$COMPOSE_PROJECT_NAME"
existing_containers=$(docker ps -aq --filter "label=$project_label")
existing_volumes=$(docker volume ls -q --filter "label=$project_label")
existing_networks=$(docker network ls -q --filter "label=$project_label")
test -z "$existing_containers$existing_volumes$existing_networks"
trap 'docker compose down -v' EXIT
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port product-master 8080)"
echo '専用DBへの接続と初回マイグレーションが成功し、状態だけを返す'
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
test "$(curl -sS -o /dev/null -w '%{http_code}' "$url/actuator/env")" = 404
test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$(docker compose ps -q db)")" = 0
check_database() {
  docker compose exec -T db psql -U product_master_app -d product_master -Atc "
    SELECT COUNT(*) FROM public.flyway_schema_history
    WHERE ((version = '1' AND script = 'V1__create_service_schema.sql')
        OR (version = '2' AND script = 'V2__create_product_master_tables.sql'))
      AND success AND installed_by = current_user
      AND current_database() = 'product_master' AND current_schema() = 'product_master'
      AND NOT (SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls FROM pg_roles WHERE rolname = current_user)
  " | grep -qx 2
}
check_database
echo '商品・SKU・原価の実DB制約を検証する'
docker compose exec -T db psql -X -v ON_ERROR_STOP=1 -U product_master_app -d product_master \
  < src/test/resources/sql/product_master_constraints.sql
# CIのLinux runnerから隔離Composeネットワークへ接続し、DBをホストへ公開せずJDBCを試験する。
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  db_address=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$(docker compose ps -q db)")
  [[ "$db_address" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]
  db_marker=$(openssl rand -hex 32)
  [[ "$db_marker" =~ ^[0-9a-f]{64}$ ]]
  # 接続先がこの使い捨てDBであることをJDBC側の各接続で確認するための目印。
  docker compose exec -T db psql -X -v ON_ERROR_STOP=1 -v marker="$db_marker" -U product_master_app -d product_master <<'SQL'
CREATE TABLE product_master.persistence_test_marker (
    token VARCHAR(64) PRIMARY KEY CHECK (token ~ '^[0-9a-f]{64}$')
);
INSERT INTO product_master.persistence_test_marker (token) VALUES (:'marker');
SQL
  PRODUCT_MASTER_JDBC_TEST_URL="jdbc:postgresql://$db_address:5432/product_master" \
    PRODUCT_MASTER_JDBC_TEST_USER=product_master_app \
    PRODUCT_MASTER_JDBC_TEST_PASSWORD="$PRODUCT_MASTER_PASSWORD" \
    PRODUCT_MASTER_JDBC_TEST_MARKER="$db_marker" \
    ./mvnw -B -ntp -Dtest=JdbcProductPersistenceIntegrationTest,JdbcSkuCostRepositoryIntegrationTest,JdbcProductCategoryRepositoryIntegrationTest,ProductPersistenceFixtureIntegrationTest test
fi
docker compose restart product-master
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port product-master 8080)"
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
check_database
