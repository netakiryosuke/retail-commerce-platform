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

export COMPOSE_PROJECT_NAME="core-check-$(openssl rand -hex 6)"
export CORE_PORT=0
export COMPOSE_FILE=compose.yaml
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
CORE_PASSWORD=$(openssl rand -hex 24)
export DB_ADMIN_PASSWORD CORE_PASSWORD
docker compose config --quiet
trap 'docker compose down -v' EXIT
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port core 8080)"
echo '専用DBへの接続と初回マイグレーションが成功し、状態だけを返す'
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
test "$(curl -sS -o /dev/null -w '%{http_code}' "$url/actuator/env")" = 404
test "$(curl -sS -o /dev/null -w '%{http_code}' "$url/")" = 404
test "$(docker inspect -f '{{(index (index .HostConfig.PortBindings "8080/tcp") 0).HostIp}}' "$(docker compose ps -q core)")" = 127.0.0.1
test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$(docker compose ps -q db)")" = 0
check_database() {
  docker compose exec -T db sh -ec 'PGPASSWORD="$CORE_PASSWORD" exec psql -h 127.0.0.1 -U core_app -d core -v ON_ERROR_STOP=1 -Atc "$1"' sh "
    SELECT COUNT(*) FROM public.flyway_schema_history
    WHERE version IN ('1', '2') AND success AND installed_by = current_user
      AND current_database() = 'core' AND current_schema() = 'core'
      AND NOT (SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls FROM pg_roles WHERE rolname = current_user)
  " | grep -qx 2
}
check_database
docker compose restart core
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port core 8080)"
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
check_database

echo '実DB停止時に情報を漏らさず503を返し、DB再開後に回復する'
docker compose stop db
wait_for_health() {
  local expected_status="$1" expected_body="$2"
  local attempt response
  for attempt in {1..8}; do
    response=$(curl -sS --max-time 12 -w '\n%{http_code}' "$url/actuator/health") || response=''
    if [[ "$response" == "$expected_body"$'\n'"$expected_status" ]]; then
      return 0
    fi
    sleep 2
  done
  return 1
}
wait_for_health 503 '{"status":"DOWN"}'
docker compose up -d --wait --wait-timeout 180 db
wait_for_health 200 '{"status":"UP"}'
check_database

if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  bash persistence-smoke.sh
fi
