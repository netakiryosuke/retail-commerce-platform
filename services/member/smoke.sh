#!/usr/bin/env bash
set -euo pipefail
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

export COMPOSE_PROJECT_NAME="member-check-$(openssl rand -hex 16)"
[[ "$COMPOSE_PROJECT_NAME" =~ ^member-check-[0-9a-f]{32}$ ]]
export MEMBER_PORT=0
compose=(docker compose -f compose.yaml -f compose.test.yaml -p "$COMPOSE_PROJECT_NAME")
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
MEMBER_PASSWORD=$(openssl rand -hex 24)
export DB_ADMIN_PASSWORD MEMBER_PASSWORD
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
  "${COMPOSE_PROJECT_NAME}-member-1"
  "${COMPOSE_PROJECT_NAME}_db_1"
  "${COMPOSE_PROJECT_NAME}_member_1"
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
        expected_service=member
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
url="http://$("${compose[@]}" port member 8080)"
echo '専用DBへの接続と初回マイグレーションが成功し、状態だけを返す'
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
test "$(curl -sS -o /dev/null -w '%{http_code}' "$url/actuator/env")" = 404
"${compose[@]}" exec -T db psql -X -v ON_ERROR_STOP=1 -U postgres -d member -Atc "
  SELECT COUNT(*) FROM flyway_schema_history
  WHERE version IN ('1', '2', '3') AND success AND installed_by = 'member'
    AND to_regnamespace('member') IS NULL
    AND to_regclass('public.members') IS NOT NULL
    AND to_regclass('public.registration_consents') IS NOT NULL
    AND to_regclass('public.identity_links') IS NOT NULL
    AND to_regclass('public.registration_consent') IS NULL
    AND to_regclass('public.identity_link') IS NULL
    AND NOT (SELECT rolsuper FROM pg_roles WHERE rolname = 'member')
" | grep -qx 3

verify_project_ownership
"${compose[@]}" restart member
"${compose[@]}" up -d --wait --wait-timeout 180
url="http://$("${compose[@]}" port member 8080)"
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'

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
db_binding=$("${compose[@]}" port db 5432)
[[ "$db_binding" =~ ^127\.0\.0\.1:([0-9]{1,5})$ ]]
db_host_port="${BASH_REMATCH[1]}"
[[ "$db_host_port" -gt 1024 && "$db_host_port" -le 65535 && "$db_host_port" -ne 5432 ]]
test "$(docker inspect -f '{{range index .HostConfig.PortBindings "5432/tcp"}}{{.HostIp}}{{end}}' "$db_container")" = 127.0.0.1
fixture_marker=$(openssl rand -hex 32)
[[ "$fixture_marker" =~ ^[0-9a-f]{64}$ ]]

# Composeで所有を確認した新規DBに限り、同一接続で初期状態を検証してから目印を作成する。
"${compose[@]}" exec -T db sh -ec 'PGPASSWORD="$MEMBER_PASSWORD" exec psql -X -q -v ON_ERROR_STOP=1 -h "$1" -U member -d member -v "fixture_address=$1" -v "fixture_marker=$2"' sh "$db_address" "$fixture_marker" <<'SQL'
BEGIN;
SELECT current_database() = 'member' AND current_user = 'member'
    AND session_user = 'member' AND current_schema() = 'public'
    AND inet_server_addr() = CAST(:'fixture_address' AS inet) AND inet_server_port() = 5432
    AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user
        AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
    AND (SELECT COUNT(*) FROM public.flyway_schema_history) = 3
    AND (SELECT COUNT(*) FROM public.flyway_schema_history
        WHERE success AND installed_by = current_user AND (
            (version = '1' AND script = 'V1__create_member_schema.sql')
            OR (version = '2' AND script = 'V2__register_members.sql')
            OR (version = '3' AND script = 'V3__constrain_member_fields.sql'))) = 3
    AND to_regclass('public.member_ci_fixture_guard') IS NULL
    AND NOT EXISTS (SELECT 1 FROM public.members)
    AND NOT EXISTS (SELECT 1 FROM public.registration_consents)
    AND NOT EXISTS (SELECT 1 FROM public.identity_links) AS fixture_verified
\gset
\if :fixture_verified
CREATE TABLE public.member_ci_fixture_guard (
    marker VARCHAR(64) PRIMARY KEY CHECK (marker ~ '^[0-9a-f]{64}$')
);
INSERT INTO public.member_ci_fixture_guard (marker) VALUES (:'fixture_marker');
\else
SELECT 1 / 0;
\endif
COMMIT;
SQL
MEMBER_JDBC_TEST_ISOLATED=true \
  MEMBER_JDBC_TEST_URL="jdbc:postgresql://127.0.0.1:$db_host_port/member" \
  MEMBER_JDBC_TEST_ADDRESS="$db_address" \
  MEMBER_JDBC_TEST_USER=member \
  MEMBER_JDBC_TEST_PASSWORD="$MEMBER_PASSWORD" \
  MEMBER_JDBC_TEST_MARKER="$fixture_marker" \
  ./mvnw -B -ntp -Dtest=RegistrationIT,GuardedMemberFixtureDataSourceTest test
