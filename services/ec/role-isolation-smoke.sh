#!/usr/bin/env bash
set -euo pipefail
trap 'echo "失敗行 $LINENO" >&2' ERR
cd "$(dirname "$0")"
# このscriptは既定Composeとは別の合成専用fixtureだけを起動する。
[[ -z "${DOCKER_HOST:-}" ]]
docker_context=$(docker context show)
docker_endpoint=$(docker context inspect "$docker_context" --format '{{.Endpoints.docker.Host}}')
[[ "$docker_endpoint" == unix://* || "$docker_endpoint" == npipe://* ]]
build_head=$(git rev-parse HEAD)
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  test "$build_head" = "$GITHUB_SHA"
fi
test -z "$(git status --porcelain --untracked-files=all)"
# 新しい成果物をこのexact checkoutから作る。通常verifyの代替ではない。
./mvnw -B -ntp clean package -DskipTests
test "$(git rev-parse HEAD)" = "$build_head"
test -z "$(git status --porcelain --untracked-files=all)"
test -f target/ec.jar
artifact_sha=$(openssl dgst -sha256 -r target/ec.jar | cut -d " " -f 1)
[[ "$artifact_sha" =~ ^[0-9a-f]{64}$ ]]
printf 'fixture checkout=%s artifact.sha256=%s\n' "$build_head" "$artifact_sha"
export COMPOSE_PROJECT_NAME="ec-role-check-$(openssl rand -hex 16)"
[[ "$COMPOSE_PROJECT_NAME" =~ ^ec-role-check-[0-9a-f]{32}$ ]]
compose=(docker compose -f src/test/resources/role-isolation/compose.yaml -p "$COMPOSE_PROJECT_NAME")
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
EC_PASSWORD=$(openssl rand -hex 24)
EC_OWNER_PASSWORD=$(openssl rand -hex 24)
EC_ROLE_FIXTURE_MARKER=$(openssl rand -hex 32)
[[ "$EC_ROLE_FIXTURE_MARKER" =~ ^[0-9a-f]{64}$ ]]
export DB_ADMIN_PASSWORD EC_PASSWORD EC_OWNER_PASSWORD EC_ROLE_FIXTURE_MARKER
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
  "${COMPOSE_PROJECT_NAME}-ec-1"
  "${COMPOSE_PROJECT_NAME}_db_1"
  "${COMPOSE_PROJECT_NAME}_ec_1"
  "${COMPOSE_PROJECT_NAME}-ec-migrate-1"
  "${COMPOSE_PROJECT_NAME}_ec-migrate_1"
  "${COMPOSE_PROJECT_NAME}-ec-grants-1"
  "${COMPOSE_PROJECT_NAME}_ec-grants_1"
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
      elif [[ "$container_name" == *-ec-migrate-1 || "$container_name" == *_ec-migrate_1 ]]; then
        expected_service=ec-migrate
      elif [[ "$container_name" == *-ec-grants-1 || "$container_name" == *_ec-grants_1 ]]; then
        expected_service=ec-grants
      else
        expected_service=ec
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
db_container=$("${compose[@]}" ps -q db)
[[ "$db_container" =~ ^[0-9a-f]{64}$ ]]
test "$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}:{{index .Config.Labels "com.docker.compose.service"}}' "$db_container")" = "$COMPOSE_PROJECT_NAME:db"
test "$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/var/lib/postgresql/data"}}{{.Type}}:{{.Name}}{{end}}{{end}}' "$db_container")" = "volume:$volume_name"
test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$db_container")" = 0
test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$("${compose[@]}" ps -q ec)")" = 0
test "$(docker inspect -f '{{.State.ExitCode}}' "$("${compose[@]}" ps -a -q ec-migrate)")" = 0
test "$(docker inspect -f '{{.State.ExitCode}}' "$("${compose[@]}" ps -a -q ec-grants)")" = 0
for service in ec ec-migrate; do
  service_container=$("${compose[@]}" ps -a -q "$service")
  [[ "$service_container" =~ ^[0-9a-f]{64}$ ]]
  test "$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/app/ec.jar"}}{{.Type}}:{{.RW}}{{end}}{{end}}' "$service_container")" = "bind:false"
done
test "$("${compose[@]}" exec -T ec sha256sum /app/ec.jar | cut -d " " -f 1)" = "$artifact_sha"
"${compose[@]}" exec -T db sh -ec 'PGPASSWORD="$EC_OWNER_PASSWORD" exec psql -X -h 127.0.0.1 -U ec_owner -d ec -v ON_ERROR_STOP=1 -v "fixture_marker=$EC_ROLE_FIXTURE_MARKER"' < src/test/resources/role-isolation/verify-owner.sql
"${compose[@]}" exec -T db sh -ec 'PGPASSWORD="$EC_PASSWORD" exec psql -X -h 127.0.0.1 -U ec_app -d ec -v ON_ERROR_STOP=1 -v "fixture_marker=$EC_ROLE_FIXTURE_MARKER"' < src/test/resources/role-isolation/verify-runtime.sql
verify_project_ownership
"${compose[@]}" restart ec
ec_container=$("${compose[@]}" ps -q ec)
[[ "$ec_container" =~ ^[0-9a-f]{64}$ ]]
for attempt in $(seq 1 60); do
  health=$(docker inspect -f '{{.State.Health.Status}}' "$ec_container")
  [[ "$health" == healthy ]] && break
  sleep 2
done
[[ "$health" == healthy ]]
verify_project_ownership
"${compose[@]}" exec -T db sh -ec 'PGPASSWORD="$EC_OWNER_PASSWORD" exec psql -X -h 127.0.0.1 -U ec_owner -d ec -v ON_ERROR_STOP=1 -v "fixture_marker=$EC_ROLE_FIXTURE_MARKER"' < src/test/resources/role-isolation/verify-owner.sql
"${compose[@]}" exec -T db sh -ec 'PGPASSWORD="$EC_PASSWORD" exec psql -X -h 127.0.0.1 -U ec_app -d ec -v ON_ERROR_STOP=1 -v "fixture_marker=$EC_ROLE_FIXTURE_MARKER"' < src/test/resources/role-isolation/verify-runtime.sql
test "$(git rev-parse HEAD)" = "$build_head"
test "$(openssl dgst -sha256 -r target/ec.jar | cut -d " " -f 1)" = "$artifact_sha"
