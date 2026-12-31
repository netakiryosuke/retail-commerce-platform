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

export COMPOSE_PROJECT_NAME="point-check-$(openssl rand -hex 6)"
export POINT_PORT=0
export COMPOSE_FILE=compose.yaml
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
POINT_PASSWORD=$(openssl rand -hex 24)
export DB_ADMIN_PASSWORD POINT_PASSWORD
docker compose config --quiet
trap 'docker compose down -v' EXIT
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port point 8080)"
echo '専用DBへの接続と初回マイグレーションが成功し、状態だけを返す'
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
test "$(curl -sS -o /dev/null -w '%{http_code}' "$url/actuator/env")" = 404
test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$(docker compose ps -q db)")" = 0
check_database() {
  docker compose exec -T db sh -c 'PGPASSWORD="$POINT_PASSWORD" psql -h 127.0.0.1 -U point_app -d point -Atc "$1"' check "
    SELECT COUNT(*) FROM public.flyway_schema_history
    WHERE version = '1' AND success AND installed_by = current_user
      AND current_database() = 'point' AND current_schema() = 'point'
      AND NOT (SELECT rolsuper OR rolcreatedb OR rolcreaterole FROM pg_roles WHERE rolname = current_user)
  " | grep -qx 1
}
check_database
test "$(docker inspect -f '{{with index .HostConfig.PortBindings "8080/tcp"}}{{(index . 0).HostIp}}{{end}}' "$(docker compose ps -q point)")" = 127.0.0.1
echo 'DB停止時は503になり、DBのみ再起動してアプリを再起動せず復旧する'
application_container=$(docker compose ps -q point)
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
docker compose stop db
wait_for_health 503 '{"status":"DOWN"}'
docker compose start db
wait_for_health 200 '{"status":"UP"}'
test "$(docker compose ps -q point)" = "$application_container"
test "$(docker inspect -f '{{.State.StartedAt}}' "$application_container")" = "$application_started"
check_database
docker compose restart point
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port point 8080)"
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
check_database
