# ローカル Kafka 基盤

[#19 設計](../../../docs/CORE_SALES_EVENTS.md) に基づく開発・結合試験専用の Apache Kafka JVM 版 4.2.2（単一 KRaft broker/controller）。Docker Compose V2 が必要。AWS やアプリケーションの起動は不要。

## 起動と停止

リポジトリルートから実行する。broker の health は Kafka API の応答で判断し、初期化は別途成功終了を確認する。

```sh
cd infra/local/kafka
docker compose -p retail-kafka-dev --profile dev config --quiet
docker compose -p retail-kafka-dev --profile dev up -d --wait --wait-timeout 180 kafka
docker compose -p retail-kafka-dev --profile dev run --rm kafka-topics
```

初期化は再実行可能。既存 topic の partition/RF/保持期間などが異なる場合は異常終了する。勝手な topic 作成は無効化している。

| Topic | 用途・group | partition / RF / minISR | 保持 |
| --- | --- | --- | --- |
| retail.ec.order-events.v1 | EC 発行、core-sales-v1 / point-ledger-v1 | 3 / 1 / 1 | 7日 |
| retail.core.order-events.dlt.v1 | 基幹 Consumer 専用 DLT | 3 / 1 / 1 | 30日 |
| retail.point.order-events.dlt.v1 | ポイント Consumer 専用 DLT | 3 / 1 / 1 | 30日 |

注文キーは orderId、UTF-8 JSON の v1 契約は設計書・共有 schema を参照。後続候補の member lifecycle topic は作らない。本変更では共有 schema/fixture の型・業務イベント契約を変更しない。

```sh
docker compose -p retail-kafka-dev --profile dev down
```

named volume に log/metadata を保持するので通常停止・再作成でもデータは残る。開発データを意図的に全消去する場合だけ `down -v` を使う。

## 疎通確認

```sh
bash smoke.sh
```

一時プロジェクト内で同一キーの 2 レコードを produce/consume し、独立した 2 group と DLT 各 topic で内容を確認。topic 初期化を繰り返し、broker コンテナを再作成して保存済みメッセージを再読込する。最後に一時コンテナ・volume を削除する。合成データは業務 schema に適合させないため、実サービスや既存環境には投入しない。受信・再送・冪等性・認可・監査の業務検証は対応する Producer/Consumer/復旧 Issue で行い、この疎通をそれらの代わりにしない。

## 接続・認可境界

- broker/controller のホスト公開ポートは設定せず、内部 Compose network `retail-kafka-dev_events` のみ。参加を許可した開発用コンテナは `kafka:9092` に接続する。公開 UI/BFF やブラウザは接続させない。
- 単独起動と疎通のため dev は PLAINTEXT であり、network 内の利用者を認証・ACL で分離する実装ではない。信頼されたローカル環境・合成データ限定。group ID は用途分離であって認証・認可ではない。
- 本番想定では、EC Producer に注文 topic 書込、基幹/ポイント Consumer に注文 topic 読込・各自 group と専用 DLT 書込権限だけを付与する。DLT 閲覧/元 topic 再投入は別運用権限と監査を要求する。一般アプリには topic 作成/管理権限を与えない。

## MSK への切替境界

後続の Spring サービスは broker の DNS/port をコードに埋め込まない。Spring Kafka の外部設定 `SPRING_KAFKA_BOOTSTRAP_SERVERS`、`SPRING_KAFKA_SECURITY_PROTOCOL`（dev は `PLAINTEXT`、MSK IAM の候補は `SASL_SSL`）を環境ごとに供給する。MSK IAM で必要な SASL mechanism / login / callback の設定と公式 IAM ライブラリは、その認証方式採用時に各サービス/配備構成へ供給する。秘密や資格情報はここに置かない。dev の group・topic 契約は維持し、production は非公開の複数 AZ、RF3/minISR2、TLS と用途別認可を #24 で設計・検証する。実ブローカー対応版・Spring Kafka クライアントとの互換性は配備前に再確認する。MSK 未接続・未構築。

4.2.2 は MSK 4.2.x と同系列の公式修正版。公式 image の Temurin 21.0.12 に対する [CVE-2026-114938 の公式緩和策](https://kafka.apache.org/blog/2026/11/19/mitigating-cve-2026-114938-java4shell-in-apache-kafka-deployments/) として、broker と CLI の両方で `KAFKA_OPTS=-XX:-UseBASE64Intrinsics` を指定する。修正 JRE が同梱された公式 image に更新した時点で再評価する。

公式資料: [Kafka 4.2 JVM image と Quickstart](https://kafka.apache.org/42/getting-started/quickstart/)、[4.2.2 Docker example](https://github.com/apache/kafka/blob/4.2.2/docker/examples/docker-compose-files/single-node/plaintext/docker-compose.yml)、[Kafka security advisories](https://kafka.apache.org/cve-list/)、[MSK 対応版](https://docs.aws.amazon.com/msk/latest/developerguide/supported-kafka-versions.html)。固定 digest は Docker Registry の apache/kafka:4.2.2 OCI index を確認した値。
