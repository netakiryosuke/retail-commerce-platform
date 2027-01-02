#!/usr/bin/env bash
set -euo pipefail
trap 'echo "Core persistence smoke failed at line $LINENO" >&2' ERR
cd "$(dirname "$0")"

test "${GITHUB_ACTIONS:-}" = true
test "${RUNNER_ENVIRONMENT:-}" = github-hosted
test "${RUNNER_OS:-}" = Linux
test "$(id -u)" != 0
test -n "${RUNNER_TEMP:-}"
test -n "${JAVA_HOME:-}"
test -x "$JAVA_HOME/bin/java"
test -d "$HOME/.m2/repository"
test -d "$HOME/.m2/wrapper/dists"
test -f target/core.jar
test -z "$(git status --porcelain --untracked-files=all -- src pom.xml mvnw .mvn)"

project="core-persistence-check-$(openssl rand -hex 16)"
[[ "$project" =~ ^core-persistence-check-[0-9a-f]{32}$ ]]
project_label="com.docker.compose.project=$project"
volume_name="${project}_data"
network_name="${project}_default"
test_name="${project}-tests"
expected_container_names=(
  "${project}-db-1" "${project}_db_1"
  "${project}-core-1" "${project}_core_1"
  "$test_name"
)

existing_containers=$(docker ps -aq --filter "label=$project_label")
existing_volumes=$(docker volume ls -q --filter "label=$project_label")
existing_networks=$(docker network ls -q --filter "label=$project_label")
existing_names=$(docker ps -a --format '{{.Names}}')
existing_volume_names=$(docker volume ls --format '{{.Name}}')
existing_network_names=$(docker network ls --format '{{.Name}}')
if [[ -n "$existing_containers$existing_volumes$existing_networks" ]] ||
   grep -Fxq "$volume_name" <<< "$existing_volume_names" ||
   grep -Fxq "$network_name" <<< "$existing_network_names"; then
  echo 'Existing Compose resource collision; refusing to start.' >&2
  exit 1
fi
for name in "${expected_container_names[@]}"; do
  if grep -Fxq "$name" <<< "$existing_names"; then
    echo 'Existing container collision; refusing to start.' >&2
    exit 1
  fi
done

verify_project_ownership() {
  local names labels name service resources
  names=$(docker volume ls --format '{{.Name}}') || return 1
  if grep -Fxq "$volume_name" <<< "$names"; then
    labels=$(docker volume inspect -f '{{index .Labels "com.docker.compose.project"}}:{{index .Labels "com.docker.compose.volume"}}' "$volume_name") || return 1
    [[ "$labels" == "$project:data" ]] || return 1
  fi
  resources=$(docker volume ls -q --filter "label=$project_label") || return 1
  [[ -z "$resources" || "$resources" == "$volume_name" ]] || return 1
  names=$(docker network ls --format '{{.Name}}') || return 1
  if grep -Fxq "$network_name" <<< "$names"; then
    labels=$(docker network inspect -f '{{index .Labels "com.docker.compose.project"}}:{{index .Labels "com.docker.compose.network"}}' "$network_name") || return 1
    [[ "$labels" == "$project:default" ]] || return 1
  fi
  resources=$(docker network ls --format '{{.Name}}' --filter "label=$project_label") || return 1
  [[ -z "$resources" || "$resources" == "$network_name" ]] || return 1
  names=$(docker ps -a --format '{{.Names}}') || return 1
  for name in "${expected_container_names[@]}"; do
    if grep -Fxq "$name" <<< "$names"; then
      case "$name" in
        *-db-1|*_db_1) service=db ;;
        *-core-1|*_core_1) service=core ;;
        "$test_name") service=tests ;;
        *) return 1 ;;
      esac
      labels=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}:{{index .Config.Labels "com.docker.compose.service"}}' "$name") || return 1
      [[ "$labels" == "$project:$service" ]] || return 1
    fi
  done
  resources=$(docker ps -a --format '{{.Names}}' --filter "label=$project_label") || return 1
  while IFS= read -r name; do
    [[ -z "$name" ]] && continue
    case "$name" in
      "${project}-db-1"|"${project}_db_1"|"${project}-core-1"|"${project}_core_1"|"$test_name") ;;
      *) return 1 ;;
    esac
  done <<< "$resources"
}

fixture_dir=$(mktemp -d "$RUNNER_TEMP/core-persistence.XXXXXXXX")
trap 'rm -rf -- "$fixture_dir"' EXIT
db_port=$((20000 + 16#$(openssl rand -hex 2) % 40000))
[[ "$db_port" =~ ^[0-9]{5}$ && "$db_port" != 5432 ]]
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
CORE_PASSWORD=$(openssl rand -hex 24)
CORE_JDBC_TEST_MARKER=$(openssl rand -hex 32)
[[ "$CORE_JDBC_TEST_MARKER" =~ ^[0-9a-f]{64}$ ]]
export DB_ADMIN_PASSWORD CORE_PASSWORD CORE_JDBC_TEST_MARKER
export CORE_PORT=0

cat > "$fixture_dir/compose.override.yaml" <<EOF
services:
  db:
    command: ["postgres", "-p", "$db_port"]
    environment:
      PGPORT: "$db_port"
    healthcheck:
      test: ["CMD", "pg_isready", "-h", "127.0.0.1", "-p", "$db_port", "-U", "core_app", "-d", "core"]
  core:
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://db:$db_port/core
    ports: !reset []
EOF
compose=(docker compose -f "$PWD/compose.yaml" -f "$fixture_dir/compose.override.yaml" -p "$project")
"${compose[@]}" config --quiet

cleanup() {
  local status=$? test_id
  trap - EXIT
  if verify_project_ownership; then
    test_id=$(docker ps -aq --filter "name=^/$test_name$" --filter "label=$project_label") || status=1
    if [[ -n "$test_id" ]]; then
      docker rm -f "$test_id" >/dev/null || status=1
    fi
    "${compose[@]}" down -v || status=1
  else
    echo 'Compose ownership check failed; refusing resource deletion.' >&2
    status=1
  fi
  rm -rf -- "$fixture_dir" || status=1
  exit "$status"
}
trap cleanup EXIT

"${compose[@]}" up -d --wait --wait-timeout 180
verify_project_ownership
db_id=$("${compose[@]}" ps -q db)
core_id=$("${compose[@]}" ps -q core)
[[ "$db_id" =~ ^[0-9a-f]{64}$ && "$core_id" =~ ^[0-9a-f]{64}$ ]]
for id in "$db_id" "$core_id"; do
  test "$(docker inspect -f '{{.HostConfig.NetworkMode}}' "$id")" = "$network_name"
  test "$(docker inspect -f '{{.HostConfig.Privileged}}' "$id")" = false
  test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$id")" = 0
done

"${compose[@]}" exec -T db sh -ec 'PGPASSWORD="$CORE_PASSWORD" exec psql -X -h 127.0.0.1 -p "$PGPORT" -U core_app -d core -v ON_ERROR_STOP=1 -Atc "$1"' sh "
    SELECT COUNT(*) FROM public.flyway_schema_history
    WHERE ((version = '1' AND script = 'V1__create_service_schema.sql')
        OR (version = '2' AND script = 'V2__create_sales_ledger.sql'))
      AND success AND installed_by = current_user
      AND (SELECT COUNT(*) FROM public.flyway_schema_history) = 2
      AND current_database() = 'core' AND current_schema() = 'core'
      AND current_user = 'core_app'
      AND inet_server_addr() = CAST('127.0.0.1' AS inet)
      AND inet_server_port() = $db_port
      AND NOT (SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
               FROM pg_roles WHERE rolname = current_user)
  " | grep -qx 2
"${compose[@]}" exec -T -e CORE_JDBC_TEST_MARKER db sh -ec \
  'PGPASSWORD="$CORE_PASSWORD" exec psql -X -h 127.0.0.1 -p "$PGPORT" -U core_app -d core -v ON_ERROR_STOP=1 -v marker="$CORE_JDBC_TEST_MARKER"' <<'SQL'
CREATE TABLE core.persistence_test_marker (token VARCHAR(64) PRIMARY KEY);
INSERT INTO core.persistence_test_marker (token) VALUES (:'marker');
SQL

mkdir -p "$fixture_dir/workspace/services/core" "$fixture_dir/home/.m2"
cp -a src pom.xml mvnw .mvn "$fixture_dir/workspace/services/core/"
cp -a "$HOME/.m2/repository" "$HOME/.m2/wrapper" "$fixture_dir/home/.m2/"
mapfile -t maven_bins < <(find "$fixture_dir/home/.m2/wrapper/dists/apache-maven-3.10.3" -type f -path '*/bin/mvn')
test "${#maven_bins[@]}" = 1
test -x "${maven_bins[0]}"
export CORE_FIXTURE_MAVEN="/fixture${maven_bins[0]#"$fixture_dir"}"
core_image=$(docker inspect -f '{{.Image}}' "$core_id")
[[ "$core_image" =~ ^sha256:[0-9a-f]{64}$ ]]
jdk_path=$(realpath "$JAVA_HOME")
verify_project_ownership

export CORE_JDBC_TEST_URL="jdbc:postgresql://127.0.0.1:$db_port/core"
export CORE_JDBC_TEST_USER=core_app
export CORE_JDBC_TEST_PASSWORD="$CORE_PASSWORD"
docker run --rm --pull never --name "$test_name" \
  --label "$project_label" --label com.docker.compose.service=tests \
  --network "container:$db_id" --user "$(id -u):$(id -g)" \
  --cap-drop ALL --security-opt no-new-privileges \
  --mount "type=bind,src=$fixture_dir,dst=/fixture" \
  --mount "type=bind,src=$jdk_path,dst=/fixture-jdk,readonly" \
  -e CORE_JDBC_TEST_URL -e CORE_JDBC_TEST_USER -e CORE_JDBC_TEST_PASSWORD -e CORE_JDBC_TEST_MARKER \
  -e JAVA_HOME=/fixture-jdk -e HOME=/fixture/home -e MAVEN_OPTS=-Duser.home=/fixture/home \
  -e CORE_FIXTURE_MAVEN \
  -w /fixture/workspace/services/core --entrypoint /bin/sh "$core_image" \
  -ec 'export PATH="$JAVA_HOME/bin:$PATH"; exec "$CORE_FIXTURE_MAVEN" -o -B -ntp -Dmaven.repo.local=/fixture/home/.m2/repository -Dtest=JdbcSaleDocumentRepositoryIntegrationTest,JdbcReturnDocumentRepositoryIntegrationTest,SalesApplicationServiceIntegrationTest test'

python3 - "$fixture_dir/workspace/services/core/target/surefire-reports" <<'PY'
import sys
from pathlib import Path
from xml.etree import ElementTree

reports = Path(sys.argv[1])
tests = {
    "JdbcSaleDocumentRepositoryIntegrationTest": "com.netakiryosuke.core.infrastructure.repository.",
    "JdbcReturnDocumentRepositoryIntegrationTest": "com.netakiryosuke.core.infrastructure.repository.",
    "SalesApplicationServiceIntegrationTest": "com.netakiryosuke.core.application.service.",
}
for name, prefix in tests.items():
    result = ElementTree.parse(reports / f"TEST-{prefix}{name}.xml").getroot()
    count = int(result.attrib["tests"])
    if count <= 0 or any(int(result.attrib[key]) != 0 for key in ("failures", "errors", "skipped")):
        raise SystemExit(f"{name}: integration test did not complete successfully")
    if name == "JdbcReturnDocumentRepositoryIntegrationTest" and not any(
        case.attrib["name"] == "summarizesSalesAndReturnsByBusinessMonth"
        and all(case.find(tag) is None for tag in ("skipped", "failure", "error"))
        for case in result.findall("testcase")
    ):
        raise SystemExit("Monthly sales integration test was not executed")
    print(f"{name}: {count} executed, zero skips/failures/errors")
PY
