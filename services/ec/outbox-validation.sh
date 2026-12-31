#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

# 専用コンテナのIDだけを後始末し、再利用される固定名や既存volumeを削除しない。
database_container=''
kafka_container=''
cleanup() {
    if [[ -n "$kafka_container" ]]; then docker rm -f "$kafka_container" >/dev/null || true; fi
    if [[ -n "$database_container" ]]; then docker rm -f "$database_container" >/dev/null || true; fi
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
    -e "POSTGRES_PASSWORD=$fixture_password" \
    postgres:17.12-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325)
database_port=$(docker port "$database_container" 5432/tcp | sed -n 's/^127\.0\.0\.1:\([0-9][0-9]*\)$/\1/p')
[[ "$database_port" =~ ^[0-9]+$ ]]
for attempt in {1..60}; do
    if docker exec "$database_container" pg_isready -h 127.0.0.1 -U ec_outbox_fixture -d ec_outbox_test; then
        break
    fi
    sleep 1
done
docker exec -e "PGPASSWORD=$fixture_password" -i "$database_container" psql -h 127.0.0.1 -v ON_ERROR_STOP=1 \
    -U ec_outbox_fixture -d ec_outbox_test <<SQL
CREATE SCHEMA fixture_control;
CREATE TABLE fixture_control.fixture_markers (marker VARCHAR(48) NOT NULL);
INSERT INTO fixture_control.fixture_markers VALUES ('$fixture_marker');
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
for attempt in {1..60}; do
    if docker exec "$kafka_container" /opt/kafka/bin/kafka-topics.sh \
        --bootstrap-server localhost:29092 --list >/dev/null 2>&1; then
        break
    fi
    sleep 1
done
docker exec "$kafka_container" /opt/kafka/bin/kafka-topics.sh \
    --bootstrap-server localhost:29092 --create --topic retail.ec.order-events.v1 \
    --partitions 3 --replication-factor 1
EC_OUTBOX_DB_TEST=true \
EC_OUTBOX_FIXTURE_DB_URL="jdbc:postgresql://127.0.0.1:$database_port/ec_outbox_test" \
EC_OUTBOX_FIXTURE_DB_PASSWORD="$fixture_password" \
EC_OUTBOX_FIXTURE_DB_TOKEN="$fixture_marker" \
EC_OUTBOX_KAFKA_TEST_BOOTSTRAP="127.0.0.1:$kafka_port" \
EC_OUTBOX_KAFKA_CLUSTER_ID="$cluster_id" \
./mvnw -B -ntp -Dtest=OutboxDeliveryDatabaseTest,OutboxFixtureDatabaseTest test
