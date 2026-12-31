#!/usr/bin/env bash
set -euo pipefail

create_topic() {
  local topic="$1"
  local retention_ms="$2"
  local description
  /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 \
    --create --if-not-exists --topic "$topic" --partitions 3 --replication-factor 1 \
    --config min.insync.replicas=1 --config "retention.ms=$retention_ms" \
    --config cleanup.policy=delete

  # 既存volumeの設定が設計と異なる場合は黙って変更せず、初期化を失敗させる。
  description=$(/opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --describe --topic "$topic")
  printf '%s\n' "$description"
  grep -Eq 'PartitionCount: 3[[:space:]]+ReplicationFactor: 1[[:space:]]' <<< "$description"
  grep -Eq '(Configs:[[:space:]]*|,)min\.insync\.replicas=1(,|$)' <<< "$description"
  grep -Eq "(Configs:[[:space:]]*|,)retention\.ms=$retention_ms(,|$)" <<< "$description"
  grep -Eq '(Configs:[[:space:]]*|,)cleanup\.policy=delete(,|$)' <<< "$description"
}

create_topic retail.ec.order-events.v1 604800000
create_topic retail.core.order-events.dlt.v1 2592000000
create_topic retail.point.order-events.dlt.v1 2592000000
