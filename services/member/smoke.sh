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

export COMPOSE_PROJECT_NAME="member-check-$(openssl rand -hex 6)"
export MEMBER_PORT=0
export COMPOSE_FILE=compose.yaml:compose.test.yaml
DB_ADMIN_PASSWORD=$(openssl rand -hex 24)
MEMBER_PASSWORD=$(openssl rand -hex 24)
export DB_ADMIN_PASSWORD MEMBER_PASSWORD
docker compose config --quiet
trap 'docker compose down -v' EXIT
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port member 8080)"
echo '専用DBへの接続と初回マイグレーションが成功し、状態だけを返す'
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'
test "$(curl -sS -o /dev/null -w '%{http_code}' "$url/actuator/env")" = 404
docker compose exec -T db psql -U postgres -d member -Atc "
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

docker compose restart member
docker compose up -d --wait --wait-timeout 180
url="http://$(docker compose port member 8080)"
test "$(curl -fsS "$url/actuator/health")" = '{"status":"UP"}'

export SPRING_DATASOURCE_URL="jdbc:postgresql://$(docker compose port db 5432)/member"
export SPRING_DATASOURCE_USERNAME=member
export SPRING_DATASOURCE_PASSWORD="$MEMBER_PASSWORD"
./mvnw -B -ntp -Dtest=RegistrationIT test
