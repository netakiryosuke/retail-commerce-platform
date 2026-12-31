#!/usr/bin/env bash
set +x
set -euo pipefail
umask 077
cd "$(dirname "$0")"
: "${JAVA_HOME:?JDK 25 JAVA_HOME is required}"
# リモートDocker daemonでは使い捨てfixtureの専有を確認できない。
[[ -z "${DOCKER_HOST:-}" ]]
docker_endpoint=$(docker context inspect "$(docker context show)" --format '{{.Endpoints.docker.Host}}')
[[ "$docker_endpoint" == unix:///* ]]

# 専用コンテナのIDだけを後始末し、再利用される固定名や既存volumeを削除しない。
database_container=''
kafka_container=''
cleanup() {
    local result=$?
    trap - EXIT
    if [[ -n "$kafka_container" ]] && ! timeout 30 docker rm -f "$kafka_container" >/dev/null; then
        printf 'Kafka container cleanup could not be confirmed\n' >&2
        result=1
    fi
    if [[ -n "$database_container" ]] && ! timeout 30 docker rm -f "$database_container" >/dev/null; then
        printf 'PostgreSQL container cleanup could not be confirmed\n' >&2
        result=1
    fi
    exit "$result"
}
trap cleanup EXIT
fixture_password=$(openssl rand -hex 24)
fixture_marker=$(openssl rand -hex 24)
cluster_id=$(openssl rand -base64 16 | tr '+/' '-_' | tr -d '=\n')
project_suffix=$(openssl rand -hex 16)
kafka_port=$(python3 - <<'PY'
import socket
with socket.socket() as listener:
    listener.bind(("127.0.0.1", 0))
    print(listener.getsockname()[1])
PY
)
database_container=$(docker run --rm -d --name "ec-outbox-db-$project_suffix" \
    -p 127.0.0.1::5432 \
    -e POSTGRES_DB=ec_outbox_test -e POSTGRES_USER=ec_outbox_fixture \
    -e PGDATA=/var/lib/postgresql/data/fixture \
    -e "POSTGRES_PASSWORD=$fixture_password" \
    postgres:17.12-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325)
database_port=$(docker port "$database_container" 5432/tcp | sed -n 's/^127\.0\.0\.1:\([0-9][0-9]*\)$/\1/p')
[[ "$database_port" =~ ^[0-9]+$ ]]
database_address=$(docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$database_container")
[[ "$database_address" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]
database_ready=false
for attempt in {1..60}; do
    if docker exec "$database_container" pg_isready -h 127.0.0.1 -U ec_outbox_fixture -d ec_outbox_test; then
        database_ready=true
        break
    fi
    sleep 1
done
[[ "$database_ready" == true ]]
docker exec -e "PGPASSWORD=$fixture_password" -e "EC_FIXTURE_MARKER=$fixture_marker" \
    -i "$database_container" psql -X -h 127.0.0.1 -v ON_ERROR_STOP=1 \
    -U ec_outbox_fixture -d ec_outbox_test <<'SQL'
SELECT current_setting('data_directory') = '/var/lib/postgresql/data/fixture'
   AND current_database() = 'ec_outbox_test'
   AND current_user = 'ec_outbox_fixture'
   AND host(inet_server_addr()) = '127.0.0.1'
   AND inet_server_port() = 5432 AS fixture_ok \gset
\if :fixture_ok
\getenv marker EC_FIXTURE_MARKER
BEGIN;
CREATE SCHEMA fixture_control;
CREATE TABLE fixture_control.fixture_markers (marker VARCHAR(48) NOT NULL);
INSERT INTO fixture_control.fixture_markers VALUES (:'marker');
COMMIT;
\else
\echo PostgreSQL fixture identity mismatch
SELECT 1 / 0;
\endif
SQL
kafka_container=$(docker run --rm -d --name "ec-outbox-kafka-$project_suffix" \
    -p "127.0.0.1:$kafka_port:9092" \
    -e "CLUSTER_ID=$cluster_id" -e KAFKA_NODE_ID=1 \
    -e KAFKA_PROCESS_ROLES=broker,controller \
    -e KAFKA_LISTENERS=EXTERNAL://:9092,CONTROLLER://:9093,INTERNAL://:29092 \
    -e "KAFKA_ADVERTISED_LISTENERS=EXTERNAL://127.0.0.1:$kafka_port,INTERNAL://localhost:29092" \
    -e KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=EXTERNAL:PLAINTEXT,CONTROLLER:PLAINTEXT,INTERNAL:PLAINTEXT \
    -e KAFKA_INTER_BROKER_LISTENER_NAME=INTERNAL \
    -e KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER \
    -e KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093 \
    -e KAFKA_AUTO_CREATE_TOPICS_ENABLE=false \
    -e KAFKA_DEFAULT_REPLICATION_FACTOR=1 -e KAFKA_MIN_INSYNC_REPLICAS=1 \
    -e KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1 -e KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS=0 \
    -e KAFKA_OPTS=-XX:-UseBASE64Intrinsics -e 'KAFKA_HEAP_OPTS=-Xms256m -Xmx512m' \
    apache/kafka:4.2.2@sha256:1213eb3943d551e5ed1fca7a4e109001cee35770b66a02a0c37a8964efe09b69)
kafka_ready=false
for attempt in {1..60}; do
    if kafka_identity=$(timeout 10 docker exec "$kafka_container" /opt/kafka/bin/kafka-cluster.sh \
        cluster-id --bootstrap-server localhost:29092 2>/dev/null); then
        printf '%s\n' "$kafka_identity" | grep -Fxq "Cluster ID: $cluster_id"
        kafka_ready=true
        break
    fi
    sleep 1
done
[[ "$kafka_ready" == true ]]
kafka_identity=$(timeout 10 docker exec "$kafka_container" /opt/kafka/bin/kafka-cluster.sh \
    cluster-id --bootstrap-server localhost:29092 2>/dev/null)
printf '%s\n' "$kafka_identity" | grep -Fxq "Cluster ID: $cluster_id"
docker exec "$kafka_container" /opt/kafka/bin/kafka-topics.sh \
    --bootstrap-server localhost:29092 --create --topic retail.ec.order-events.v1 \
    --partitions 3 --replication-factor 1
env -i "PATH=$JAVA_HOME/bin:/usr/bin:/bin" "JAVA_HOME=$JAVA_HOME" "HOME=$HOME" LANG=C.UTF-8 MAVEN_SKIP_RC=true \
    EC_OUTBOX_DB_TEST=true \
    "EC_OUTBOX_FIXTURE_DB_URL=jdbc:postgresql://127.0.0.1:$database_port/ec_outbox_test" \
    "EC_OUTBOX_FIXTURE_DB_PASSWORD=$fixture_password" \
    "EC_OUTBOX_FIXTURE_DB_TOKEN=$fixture_marker" \
    "EC_OUTBOX_FIXTURE_DB_SERVER_ADDRESS=$database_address" \
    EC_OUTBOX_FIXTURE_DB_SERVER_PORT=5432 \
    EC_OUTBOX_FIXTURE_DB_DATA_DIR=/var/lib/postgresql/data/fixture \
    "EC_OUTBOX_KAFKA_TEST_BOOTSTRAP=127.0.0.1:$kafka_port" \
    "EC_OUTBOX_KAFKA_CLUSTER_ID=$cluster_id" \
    ./mvnw -B -ntp -Dtest=TypedOutboxIntegrationTest,OutboxFixtureDatabaseTest test
