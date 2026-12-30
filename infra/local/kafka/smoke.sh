#!/usr/bin/env bash
set -euo pipefail

directory=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
project="retail-kafka-smoke-$$"
compose=(docker compose -f "$directory/compose.yaml" -p "$project" --profile dev)
order_topic=retail.ec.order-events.v1
core_dlt=retail.core.order-events.dlt.v1
point_dlt=retail.point.order-events.dlt.v1

# 実業務group/データと混ざらない専用の一時Compose環境のみを破棄する。
cleanup() {
  "${compose[@]}" down -v --remove-orphans
}
trap cleanup EXIT

"${compose[@]}" config --quiet
"${compose[@]}" up -d --wait --wait-timeout 180 kafka
"${compose[@]}" run --rm kafka-topics
"${compose[@]}" run --rm kafka-topics

produce() {
  "${compose[@]}" exec -T kafka /opt/kafka/bin/kafka-console-producer.sh \
    --bootstrap-server kafka:9092 --topic "$1" \
    --reader-property parse.key=true --reader-property key.separator=: \
    --command-property acks=all --command-property enable.idempotence=true
}

consume() {
  "${compose[@]}" exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh \
    --bootstrap-server kafka:9092 --topic "$1" --group "$2" \
    --from-beginning --max-messages "$3" --timeout-ms 30000 \
    --formatter-property print.key=true --formatter-property key.separator=:
}

expect_records() {
  local actual
  actual=$(consume "$1" "$2" "$3")
  if [[ "$actual" != "$4" ]]; then
    printf '疎通結果不一致: %s (%s)\n期待値:\n%s\n実測:\n%s\n' "$1" "$2" "$4" "$actual" >&2
    return 1
  fi
}

# 共有schemaに依存しない疎通専用データ。同じキーの順序とgroup間の独立性を確認する。
records=$'smoke-order:{"smoke":1}\nsmoke-order:{"smoke":2}'
printf '%s\n' "$records" | produce "$order_topic"
expect_records "$order_topic" smoke-core 2 "$records"
expect_records "$order_topic" smoke-point 2 "$records"

core_record='smoke-order:{"smoke":"core-dlt"}'
point_record='smoke-order:{"smoke":"point-dlt"}'
printf '%s\n' "$core_record" | produce "$core_dlt"
printf '%s\n' "$point_record" | produce "$point_dlt"
expect_records "$core_dlt" smoke-core-dlt 1 "$core_record"
expect_records "$point_dlt" smoke-point-dlt 1 "$point_record"

"${compose[@]}" up -d --force-recreate --wait --wait-timeout 180 kafka
"${compose[@]}" run --rm kafka-topics
expect_records "$order_topic" smoke-after-recreate 2 "$records"
expect_records "$core_dlt" smoke-core-after-recreate 1 "$core_record"
expect_records "$point_dlt" smoke-point-after-recreate 1 "$point_record"
printf 'Kafka疎通・topic再初期化・group分離・DLT分離・volume永続化を確認しました。\n'
