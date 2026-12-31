#!/usr/bin/env bash
set +x
set -euo pipefail
umask 077

if [[ "$#" != 2 || "$EUID" == 0 ]]; then
    printf 'Usage (non-root): bash outbox-validation-local.sh /trusted/maven-local.sh /private/maven-cache\n' >&2
    exit 2
fi
maven_helper="$1"
maven_cache="$2"
[[ "$maven_helper" == /* && -f "$maven_helper" && ! -L "$maven_helper" && "$maven_cache" == /* ]]
: "${JAVA_HOME:?source verified #205 env.sh first}"
: "${MAVEN_HOME:?source verified #205 env.sh first}"
: "${RETAIL_PG_BIN:?source verified #205 env.sh first}"
: "${RETAIL_PG_SHARE:?source verified #205 env.sh first}"
: "${RETAIL_PG_LIB:?source verified #205 env.sh first}"
: "${RETAIL_KAFKA_HOME:?source verified #205 env.sh first}"
export PATH=/usr/bin:/bin
cd "$(dirname "$0")"

# ループバックfixtureを共有していない、本人だけが管理する隔離環境が前提。
# 祖先にsymlink・他者の書込権限がある場所ではprivateなfixture名も信頼できない。
python3 - "$HOME" <<'PY'
import os
import pathlib
import stat
import sys

home = pathlib.Path(sys.argv[1])
if not home.is_absolute() or ".." in home.parts:
    raise SystemExit("fixture HOME must be an absolute private path")
for path in (home, *home.parents):
    info = path.lstat()
    if not stat.S_ISDIR(info.st_mode) or info.st_uid not in (0, os.getuid()) or info.st_mode & 0o022:
        raise SystemExit("unsafe fixture HOME ancestry")
if home.lstat().st_uid != os.getuid():
    raise SystemExit("fixture HOME must be owned by the caller")
PY
fixture="$(mktemp -d "$HOME/.retail-outbox-fixture-XXXXXXXX")"
pg_pid=''
kafka_pid=''
cleanup() {
    local result=$?
    if [[ -n "$kafka_pid" ]] && jobs -pr | grep -Fxq "$kafka_pid"; then
        kill -TERM "$kafka_pid" || true
        wait "$kafka_pid" || true
    fi
    if [[ -n "$pg_pid" ]] && jobs -pr | grep -Fxq "$pg_pid"; then
        kill -TERM "$pg_pid" || true
        wait "$pg_pid" || true
    fi
    rm -f -- "$fixture/pg-password"
    rm -rf -- "$fixture/pgdata" "$fixture/kafka-data"
    printf 'fixture logs: %s (exit=%s)\n' "$fixture" "$result"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
read -r pg_port kafka_port controller_port < <(python3 - <<'PY'
import socket
listeners = []
for _ in range(3):
    listener = socket.socket()
    listener.bind(("127.0.0.1", 0))
    listeners.append(listener)
print(*(listener.getsockname()[1] for listener in listeners))
for listener in listeners:
    listener.close()
PY
)
fixture_password="$(openssl rand -hex 24)"
fixture_marker="$(openssl rand -hex 24)"
printf '%s\n' "$fixture_password" > "$fixture/pg-password"
pg_env=(env -i "PATH=$PATH" "HOME=$fixture" "LD_LIBRARY_PATH=$RETAIL_PG_LIB")
"${pg_env[@]}" "$RETAIL_PG_BIN/initdb" -L "$RETAIL_PG_SHARE" -D "$fixture/pgdata" \
    -U ec_outbox_fixture --pwfile="$fixture/pg-password" --auth-host=scram-sha-256 \
    --auth-local=scram-sha-256 --no-locale --encoding=UTF8 > "$fixture/initdb.log" 2>&1
rm -f -- "$fixture/pg-password"
"${pg_env[@]}" "$RETAIL_PG_BIN/postgres" -D "$fixture/pgdata" \
    -h 127.0.0.1 -p "$pg_port" -k '' > "$fixture/postgres.log" 2>&1 &
pg_pid=$!
require_pg_process() {
    jobs -pr | grep -Fxq "$pg_pid"
    [[ "$(head -n 1 "$fixture/pgdata/postmaster.pid")" == "$pg_pid" ]]
}
pg_ready=false
for attempt in {1..60}; do
    jobs -pr | grep -Fxq "$pg_pid" || { printf 'own PostgreSQL stopped\n' >&2; exit 1; }
    if "${pg_env[@]}" "$RETAIL_PG_BIN/pg_isready" -h 127.0.0.1 -p "$pg_port" \
            -U ec_outbox_fixture -d postgres >/dev/null 2>&1; then
        pg_ready=true
        break
    fi
    sleep 1
done
[[ "$pg_ready" == true ]] || { printf 'PostgreSQL readiness timed out\n' >&2; exit 1; }

# DB生成とmarker書込は、各mutationと同じpsql接続で認証・実data directoryを照合する。
require_pg_process
"${pg_env[@]}" "PGPASSWORD=$fixture_password" PGCONNECT_TIMEOUT=3 "$RETAIL_PG_BIN/psql" -X \
    -h 127.0.0.1 -p "$pg_port" -U ec_outbox_fixture -d postgres -v ON_ERROR_STOP=1 \
    -v expected_dir="$fixture/pgdata" -v expected_port="$pg_port" <<'SQL'
SELECT current_setting('data_directory') = :'expected_dir'
   AND current_database() = 'postgres'
   AND current_user = 'ec_outbox_fixture'
   AND host(inet_server_addr()) = '127.0.0.1'
   AND current_setting('port') = :'expected_port' AS fixture_ok \gset
\if :fixture_ok
CREATE DATABASE ec_outbox_test;
\else
\echo PostgreSQL fixture identity mismatch
SELECT 1 / 0;
\endif
SQL
require_pg_process
"${pg_env[@]}" "PGPASSWORD=$fixture_password" "EC_FIXTURE_MARKER=$fixture_marker" \
    PGCONNECT_TIMEOUT=3 "$RETAIL_PG_BIN/psql" -X \
    -h 127.0.0.1 -p "$pg_port" -U ec_outbox_fixture -d ec_outbox_test -v ON_ERROR_STOP=1 \
    -v expected_dir="$fixture/pgdata" -v expected_port="$pg_port" <<'SQL'
SELECT current_setting('data_directory') = :'expected_dir'
   AND current_database() = 'ec_outbox_test'
   AND current_user = 'ec_outbox_fixture'
   AND host(inet_server_addr()) = '127.0.0.1'
   AND current_setting('port') = :'expected_port' AS fixture_ok \gset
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

cat > "$fixture/kafka.properties" <<EOF
process.roles=broker,controller
node.id=1
controller.quorum.bootstrap.servers=127.0.0.1:$controller_port
listeners=PLAINTEXT://127.0.0.1:$kafka_port,CONTROLLER://127.0.0.1:$controller_port
advertised.listeners=PLAINTEXT://127.0.0.1:$kafka_port
controller.listener.names=CONTROLLER
inter.broker.listener.name=PLAINTEXT
listener.security.protocol.map=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT
log.dirs=$fixture/kafka-data
auto.create.topics.enable=false
num.partitions=3
default.replication.factor=1
min.insync.replicas=1
offsets.topic.replication.factor=1
transaction.state.log.replication.factor=1
transaction.state.log.min.isr=1
group.initial.rebalance.delay.ms=0
EOF
kafka_env=(env -i "PATH=$JAVA_HOME/bin:$PATH" "JAVA_HOME=$JAVA_HOME" "HOME=$fixture"
    "KAFKA_OPTS=-XX:-UseBASE64Intrinsics" "KAFKA_HEAP_OPTS=-Xms256m -Xmx512m")
cluster_id="$("${kafka_env[@]}" "$RETAIL_KAFKA_HOME/bin/kafka-storage.sh" random-uuid)"
[[ "$cluster_id" =~ ^[A-Za-z0-9_-]{22}$ ]]
"${kafka_env[@]}" "$RETAIL_KAFKA_HOME/bin/kafka-storage.sh" format --standalone \
    -t "$cluster_id" -c "$fixture/kafka.properties" > "$fixture/kafka-format.log" 2>&1
"${kafka_env[@]}" "$RETAIL_KAFKA_HOME/bin/kafka-server-start.sh" "$fixture/kafka.properties" \
    > "$fixture/kafka.log" 2>&1 &
kafka_pid=$!
kafka_ready=false
for attempt in {1..12}; do
    jobs -pr | grep -Fxq "$kafka_pid" || { printf 'own Kafka stopped\n' >&2; exit 1; }
    if kafka_identity=$("${kafka_env[@]}" timeout 10 "$RETAIL_KAFKA_HOME/bin/kafka-cluster.sh" \
            cluster-id --bootstrap-server "127.0.0.1:$kafka_port" 2>/dev/null); then
        printf '%s\n' "$kafka_identity" | grep -Fxq "Cluster ID: $cluster_id" \
            || { printf 'Kafka fixture identity mismatch\n' >&2; exit 1; }
        kafka_ready=true
        break
    fi
    sleep 1
done
[[ "$kafka_ready" == true ]] || { printf 'Kafka readiness timed out\n' >&2; exit 1; }

# CLIの接続は別なので、直前照合に加えて隔離環境の専有を前提にする。
jobs -pr | grep -Fxq "$kafka_pid"
kafka_identity=$("${kafka_env[@]}" timeout 10 "$RETAIL_KAFKA_HOME/bin/kafka-cluster.sh" \
    cluster-id --bootstrap-server "127.0.0.1:$kafka_port" 2>/dev/null)
printf '%s\n' "$kafka_identity" | grep -Fxq "Cluster ID: $cluster_id"
jobs -pr | grep -Fxq "$kafka_pid"
"${kafka_env[@]}" "$RETAIL_KAFKA_HOME/bin/kafka-topics.sh" --bootstrap-server "127.0.0.1:$kafka_port" \
    --create --topic retail.ec.order-events.v1 --partitions 3 --replication-factor 1

require_pg_process
jobs -pr | grep -Fxq "$kafka_pid"
EC_OUTBOX_DB_TEST=true \
EC_OUTBOX_FIXTURE_DB_URL="jdbc:postgresql://127.0.0.1:$pg_port/ec_outbox_test" \
EC_OUTBOX_FIXTURE_DB_PASSWORD="$fixture_password" \
EC_OUTBOX_FIXTURE_DB_TOKEN="$fixture_marker" \
EC_OUTBOX_KAFKA_TEST_BOOTSTRAP="127.0.0.1:$kafka_port" \
EC_OUTBOX_KAFKA_CLUSTER_ID="$cluster_id" \
bash "$maven_helper" "$maven_cache" -o -B -ntp \
    -Dtest=TypedOutboxIntegrationTest,OutboxFixtureDatabaseTest test 2>&1 | tee "$fixture/integration.log"
