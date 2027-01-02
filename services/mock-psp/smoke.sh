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

export COMPOSE_PROJECT_NAME="mock-psp-check-$(openssl rand -hex 6)"
export MOCK_PSP_PORT=0
export COMPOSE_FILE=compose.yaml
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
MOCK_PSP_PASSWORD=$(openssl rand -hex 24)
export DB_ADMIN_PASSWORD MOCK_PSP_PASSWORD
docker compose config --quiet
trap 'docker compose down -v' EXIT
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port mock-psp 8080)"
echo '専用DBへの接続と初回マイグレーションが成功し、状態だけを返す'
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
check_unauthorized() {
  curl -sS -i "$url$1" | python3 -c '
import json
import sys
import uuid

head, separator, body = sys.stdin.read().replace("\r\n", "\n").partition("\n\n")
assert separator
status, *header_lines = head.splitlines()
assert status.split()[1] == "401"
headers = dict((name.lower(), value.strip()) for name, value in
               (line.split(":", 1) for line in header_lines))
assert headers["content-type"].split(";", 1)[0] == "application/problem+json"
assert headers["www-authenticate"] == "Bearer"
assert headers["cache-control"] == "no-store"
problem = json.loads(body)
assert set(problem) == {"type", "title", "status", "detail", "instance", "code", "correlationId"}
assert problem["type"] == "about:blank"
assert problem["title"] == "Unauthorized"
assert problem["status"] == 401
assert problem["detail"] == "Authentication is required."
assert problem["code"] == "UNAUTHORIZED"
assert problem["instance"].startswith("urn:uuid:")
assert uuid.UUID(problem["instance"].removeprefix("urn:uuid:")).version == 4
assert uuid.UUID(problem["correlationId"]).version == 4
'
}
check_unauthorized /actuator/env
test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$(docker compose ps -q db)")" = 0
test "$(docker inspect -f '{{range index .HostConfig.PortBindings "8080/tcp"}}{{.HostIp}}{{end}}' "$(docker compose ps -q mock-psp)")" = 127.0.0.1
check_unauthorized /
check_database() {
  docker compose exec -T db psql -U mock_psp_app -d mock_psp -Atc "
    SELECT COUNT(*) FROM public.flyway_schema_history
    WHERE version IN ('1', '2', '3') AND success AND installed_by = current_user
      AND current_database() = 'mock_psp' AND current_schema() = 'mock_psp'
      AND NOT (SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls FROM pg_roles WHERE rolname = current_user)
  " | grep -qx 3
}
check_database

echo '決済DDLの制約と予定期限・再送作成時刻の保持を実DBで検証する'
docker compose exec -T db psql -X -v ON_ERROR_STOP=1 -U mock_psp_app -d mock_psp \
  < src/test/resources/sql/payment_constraints.sql
# CIのLinux runnerから隔離Composeネットワークへ接続し、DBをホストへ公開しない。
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  db_address=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$(docker compose ps -q db)")
  [[ "$db_address" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]
  fixture_marker=$(openssl rand -hex 32)
  docker compose exec -T db psql -X -q -v ON_ERROR_STOP=1 -U mock_psp_app -d mock_psp \
    -v "fixture_marker=$fixture_marker" <<'SQL'
CREATE TABLE mock_psp.psp_ci_fixture_guard (
    marker VARCHAR(64) PRIMARY KEY
);
INSERT INTO mock_psp.psp_ci_fixture_guard (marker) VALUES (:'fixture_marker');
SQL
  customer_write_report=target/surefire-reports/TEST-com.netakiryosuke.mockpsp.infrastructure.repository.JdbcPaymentCustomerWriteIntegrationTest.xml
  rm -f "$customer_write_report"
  MOCK_PSP_JDBC_TEST_ISOLATED=true \
    MOCK_PSP_JDBC_TEST_MARKER="$fixture_marker" \
    MOCK_PSP_JDBC_TEST_URL="jdbc:postgresql://$db_address:5432/mock_psp" \
    MOCK_PSP_JDBC_TEST_USER=mock_psp_app \
    MOCK_PSP_JDBC_TEST_PASSWORD="$MOCK_PSP_PASSWORD" \
    ./mvnw -B -ntp -Dtest=JdbcAuthorizationRepositoryIntegrationTest,JdbcRefundRepositoryIntegrationTest,JdbcPaymentCustomerWriteIntegrationTest,GuardedPspFixtureDataSourceTest test
  python3 - "$customer_write_report" <<'PYTEST'
import sys
from xml.etree import ElementTree

suite = ElementTree.parse(sys.argv[1]).getroot()
assert suite.attrib["tests"] == "2"
assert all(suite.attrib[name] == "0" for name in ("errors", "failures", "skipped"))
assert len(suite.findall("testcase")) == 2
assert all(case.find("skipped") is None and case.find("failure") is None and case.find("error") is None
           for case in suite.findall("testcase"))
PYTEST
fi

echo '実DB停止時に情報を漏らさず503を返し、DBのみ再開後に同じアプリで回復する'
application_container=$(docker compose ps -q mock-psp)
application_started=$(docker inspect -f '{{.State.StartedAt}}' "$application_container")
wait_for_health() {
  local expected_status="$1" expected_body="$2"
  local attempt response
  for attempt in {1..6}; do
    response=$(curl -sS --max-time 35 -w '\n%{http_code}' "$url/actuator/health") || response=''
    if [[ "$response" == "$expected_body"$'\n'"$expected_status" ]]; then
      return 0
    fi
    sleep 2
  done
  return 1
}
docker compose stop db
wait_for_health 503 '{"status":"DOWN"}'
docker compose start db
wait_for_health 200 '{"status":"UP"}'
test "$(docker compose ps -q mock-psp)" = "$application_container"
test "$(docker inspect -f '{{.State.StartedAt}}' "$application_container")" = "$application_started"
check_database

docker compose restart mock-psp
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port mock-psp 8080)"
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
check_database
