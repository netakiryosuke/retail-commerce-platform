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
export MEMBER_PORT=0
export COMPOSE_FILE=compose.yaml:compose.test.yaml
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
MEMBER_PASSWORD=$(openssl rand -hex 24)
export DB_ADMIN_PASSWORD MEMBER_PASSWORD
docker compose config --quiet
test -z "${DOCKER_HOST:-}${DOCKER_CONTEXT:-}"
test "$(docker context show)" = default
test "$(docker context inspect default --format '{{.Endpoints.docker.Host}}')" = unix:///var/run/docker.sock
project_label="com.docker.compose.project=$COMPOSE_PROJECT_NAME"
test -z "$(docker ps -aq --filter "label=$project_label")"
test -z "$(docker volume ls -q --filter "label=$project_label")"
test -z "$(docker network ls -q --filter "label=$project_label")"
if docker volume inspect "${COMPOSE_PROJECT_NAME}_data" >/dev/null 2>&1 ||
   docker network inspect "${COMPOSE_PROJECT_NAME}_default" >/dev/null 2>&1; then
  exit 1
fi
verify_project_ownership() {
  local container service name volumes networks
  local containers
  containers=$(docker ps -aq --filter "label=$project_label") || return 1
  while IFS= read -r container; do
    [[ -n "$container" ]] || continue
    service=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$container") || return 1
    [[ "$service" == db || "$service" == member ]] || return 1
    name=$(docker inspect -f '{{.Name}}' "$container") || return 1
    [[ "$name" == "/${COMPOSE_PROJECT_NAME}-$service-1" || "$name" == "/${COMPOSE_PROJECT_NAME}_${service}_1" ]] || return 1
    test "$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' "$container")" = "$COMPOSE_PROJECT_NAME" || return 1
  done <<< "$containers"
  volumes=$(docker volume ls -q --filter "label=$project_label") || return 1
  networks=$(docker network ls --format '{{.Name}}' --filter "label=$project_label") || return 1
  [[ -z "$volumes" || "$volumes" == "${COMPOSE_PROJECT_NAME}_data" ]] || return 1
  [[ -z "$networks" || "$networks" == "${COMPOSE_PROJECT_NAME}_default" ]] || return 1
  if docker volume inspect "${COMPOSE_PROJECT_NAME}_data" >/dev/null 2>&1; then
    test "$(docker volume inspect -f '{{index .Labels "com.docker.compose.project"}}' "${COMPOSE_PROJECT_NAME}_data")" = "$COMPOSE_PROJECT_NAME" || return 1
  fi
  if docker network inspect "${COMPOSE_PROJECT_NAME}_default" >/dev/null 2>&1; then
    test "$(docker network inspect -f '{{index .Labels "com.docker.compose.project"}}' "${COMPOSE_PROJECT_NAME}_default")" = "$COMPOSE_PROJECT_NAME" || return 1
  fi
}
cleanup() {
  local original_status=$? cleanup_status=0
  trap - EXIT
  if ! verify_project_ownership; then
    echo 'Compose所有ラベルを確認できないため、破棄を中止します。' >&2
    cleanup_status=1
  elif ! docker compose down -v; then
    cleanup_status=1
  fi
  if (( original_status != 0 )); then
    exit "$original_status"
  fi
  exit "$cleanup_status"
}
trap cleanup EXIT
docker compose up -d --wait --wait-timeout 180
verify_project_ownership
url="http://$(docker compose port member 8080)"
echo '専用DBへの接続と初回マイグレーションが成功し、状態だけを返す'
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
test "$(curl -sS -o /dev/null -w '%{http_code}' "$url/actuator/env")" = 404
docker compose exec -T db psql -U postgres -d member -Atc "
  SELECT COUNT(*) FROM flyway_schema_history
  WHERE success AND installed_by = 'member'
    AND ((version = '1' AND script = 'V1__create_member_schema.sql')
      OR (version = '2' AND script = 'V2__register_members.sql')
      OR (version = '3' AND script = 'V3__constrain_member_fields.sql')
      OR (version = '4' AND script = 'V4__create_idempotency_records.sql')
      OR (version = '5' AND script = 'V5__create_marketing_consent_histories.sql')
      OR (version = '6' AND script = 'V6__create_withdrawal_requests.sql'))
    AND (SELECT COUNT(*) FROM flyway_schema_history) = 6
    AND to_regnamespace('member') IS NULL
    AND to_regclass('public.members') IS NOT NULL
    AND to_regclass('public.registration_consents') IS NOT NULL
    AND to_regclass('public.identity_links') IS NOT NULL
    AND to_regclass('public.idempotency_records') IS NOT NULL
    AND to_regclass('public.marketing_consent_histories') IS NOT NULL
    AND to_regclass('public.withdrawal_requests') IS NOT NULL
    AND to_regclass('public.registration_consent') IS NULL
    AND to_regclass('public.identity_link') IS NULL
    AND NOT (SELECT rolsuper FROM pg_roles WHERE rolname = 'member')
" | grep -qx 6

docker compose restart member
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port member 8080)"
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'

export SPRING_DATASOURCE_URL="jdbc:postgresql://$(docker compose port db 5432)/member"
export SPRING_DATASOURCE_USERNAME=member
export SPRING_DATASOURCE_PASSWORD="$MEMBER_PASSWORD"
./mvnw -B -ntp -Dtest=RegistrationIT test

if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  verify_project_ownership
  db_ref=$(docker compose ps -q db)
  test -n "$db_ref"
  db_id=$(docker inspect -f '{{.Id}}' "$db_ref")
  [[ "$db_id" =~ ^[0-9a-f]{64}$ ]]
  test "$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}:{{index .Config.Labels "com.docker.compose.service"}}' "$db_id")" = "$COMPOSE_PROJECT_NAME:db"
  test "$(docker inspect -f '{{.Config.Image}}' "$db_id")" = 'postgres:17.12-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325'
  db_address=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$db_id")
  [[ "$db_address" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]
  marker=$(openssl rand -hex 32)
  [[ "$marker" =~ ^[0-9a-f]{64}$ ]]
  echo "::add-mask::$marker"
  echo "::add-mask::$MEMBER_PASSWORD"
  docker compose exec -T db sh -ec 'export PGPASSWORD="$MEMBER_PASSWORD"; exec psql -X -h 127.0.0.1 -U member -d member -v ON_ERROR_STOP=1 -v marker="$1"' sh "$marker" <<'SQL'
SELECT 1 / CASE WHEN current_database() = 'member' AND current_user = 'member'
    AND session_user = 'member' AND current_schema() = 'public'
    AND inet_server_addr() = '127.0.0.1'::inet AND inet_server_port() = 5432
    AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user
        AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
    AND (SELECT COUNT(*) FROM public.flyway_schema_history) = 6
    AND (SELECT COUNT(*) FROM public.flyway_schema_history WHERE success AND installed_by = current_user
        AND ((version = '1' AND script = 'V1__create_member_schema.sql')
          OR (version = '2' AND script = 'V2__register_members.sql')
          OR (version = '3' AND script = 'V3__constrain_member_fields.sql')
          OR (version = '4' AND script = 'V4__create_idempotency_records.sql')
          OR (version = '5' AND script = 'V5__create_marketing_consent_histories.sql')
          OR (version = '6' AND script = 'V6__create_withdrawal_requests.sql'))) = 6
    THEN 1 ELSE 0 END;
CREATE TABLE public.member_idempotency_test_marker (
    token VARCHAR(64) PRIMARY KEY CHECK (token ~ '^[0-9a-f]{64}$')
);
INSERT INTO public.member_idempotency_test_marker (token) VALUES (:'marker');
SQL
  MEMBER_IDEMPOTENCY_TEST_URL="jdbc:postgresql://$db_address:5432/member" \
    MEMBER_IDEMPOTENCY_TEST_USER=member MEMBER_IDEMPOTENCY_TEST_PASSWORD="$MEMBER_PASSWORD" \
    MEMBER_IDEMPOTENCY_TEST_MARKER="$marker" \
    ./mvnw -B -ntp -Dtest=JdbcIdempotencyRecordRepositoryIntegrationTest,JdbcMemberIdentityLinkRepositoryIntegrationTest test
  python3 - <<'PY'
from xml.etree import ElementTree
for test_class, expected in [
    ("JdbcIdempotencyRecordRepositoryIntegrationTest", 5),
    ("JdbcMemberIdentityLinkRepositoryIntegrationTest", 1),
]:
    report = f"target/surefire-reports/TEST-com.netakiryosuke.member.infrastructure.repository.{test_class}.xml"
    suite = ElementTree.parse(report).getroot()
    assert int(suite.attrib["tests"]) == expected and len(suite.findall("testcase")) == expected
    assert all(suite.attrib.get(key, "0") == "0" for key in ("failures", "errors", "skipped"))
PY
fi
