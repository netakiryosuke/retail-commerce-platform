# EC バックエンドの開発基盤

[設計書](../../docs/PRODUCT_PRICE_TAX_INVENTORY.md) のうち #48 は単体起動までを扱います。業務テーブル・業務 API・他サービス接続はありません。

JDK 25、Python 3、Docker Compose v2、Bash、curl、OpenSSL を用意し、このディレクトリで実行します。

```bash
./mvnw -B -ntp clean verify
./smoke.sh
export DB_ADMIN_PASSWORD="$(openssl rand -hex 24)"
export EC_PASSWORD="$(openssl rand -hex 24)"
docker compose up -d --wait
curl -fsS http://127.0.0.1:8082/actuator/health
docker compose down
```

DB はホストに公開しません。専用 DB `ec` とロール `ec_app` を初期化し、Flyway が専用スキーマを作成します。既存ボリュームの再利用には初回と同じパスワードが必要です。ヘルスはループバック限定で状態のみを返します。smoke.sh は別の一時環境で適用履歴・権限・再起動・非公開範囲を確認し、試験用ボリュームを片付けます。

[会員基盤と同じ検査手順](../member/README.md)で Harness 0.6.0 の全 Java 規約セット、ビルド、埋め込み SQL、マイグレーションを検査します。OpenAPI は対象追加時に有効化されます。

[一時除外 #68](https://github.com/netakiryosuke/retail-commerce-platform/issues/68) は業務 Domain が未作成の間の `layered.domain-dependency` だけです。#54 または先行する最初の業務 Domain 実装 と同じ PR で POM のこの除外を削除し、実際の Domain が検出されること、一時コピーで Domain から Infrastructure への依存が FAIL になること、元のコードで全規約の検査が通ることを確認してからマージします。

差分検査は完全な Git 履歴で以下を実行します。

```bash
./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.6.0:check-diff \
  -Dharness.repository="$(git rev-parse --show-toplevel)" \
  -Dharness.base="$(git rev-parse origin/main)" -Dharness.head="$(git rev-parse HEAD)"
```

## #106 Outbox 配信基盤（検証候補）

- `OrderEventOutbox.append` は元の注文ロック・業務TXを前提とするポート。TXを強制し、既存イベントの不変なJSONを蓄積する。受け付けるイベントは共有schemaおよび業務制約を呼出元で検証済みとする。
- ワーカーは `ec.outbox.enabled=true` と `ec.outbox.bootstrap-servers` を指定した場合のみ開始する。実行環境から非公開Kafkaの名前解決・接続を確保する（既定の単体起動では配信を有効にしない）。実Kafkaのtopic作成は #108 に従う。
- 送信は固定topic・注文IDキー、Kafka ack後のみ現在の処理権でSENTに更新する。処理権期限120秒、送信予算は最大50秒（初回メタデータ等の待機10秒と送信応答待機40秒）。失敗時は最大256秒の指数backoffを設定する。DB/Kafka間の分散TXは持たず、結果不明時は元のeventId/キー/同じ保存JSONを再送する。送信順序は先行未送信で後続を止める。期限切れ旧ワーカーのKafkaへの遅延重複自体はあり得るため、Consumer側の冪等性を必要とする。
- 未送信件数と最古発生時刻を定期記録し、エラーはeventIdのみ記録する。ペイロードをログに出力しない。保持期間や削除の機構は追加しない。
- **未解決の依存:** 現時点で `ec_orders` の実表が未作成のため、V2候補では設計上の外部キーをまだ確定できない。#76等の注文テーブル導入と整合する外部キーを追加・検証すること。元の業務TXとの一体化（取消operationからの不変cancellationIdを含む）、型付き業務イベントの共有schema・ID/金額/PII検証、実認可監査、実環境での連携試験は対応業務PRで実施する。この候補だけでは業務の成立・取消・出荷・返金の発行を提供せず、#106の完全な受入条件を満たさない。
- POM候補にはKafkaクライアント新規依存とV2のHarness検査登録のみを追加した。差分検査のfingerprintを確認しPOの例外承認を得るまではマージしない（台帳は未変更）。

既定の単体テストに加え、専用の使い捨てPostgreSQLデータベース `ec_outbox_test` と、必要に応じて #108 の使い捨てKafka（固定topic作成済み）を用いて、以下の環境変数を対象環境内で指定して実行する。実データのDBや共有Kafkaを使用しない。

```bash
EC_OUTBOX_DB_TEST=true \
SPRING_DATASOURCE_URL=jdbc:postgresql://db:5432/ec_outbox_test \
SPRING_DATASOURCE_USERNAME=ec_app \
SPRING_DATASOURCE_PASSWORD="$EC_TEST_PASSWORD" \
EC_OUTBOX_KAFKA_TEST_BOOTSTRAP=kafka:9092 \
./mvnw -B -ntp -Dtest=OutboxDeliveryDatabaseTest test
```

Kafka環境変数を省略した場合、実DBケースだけを実行する。実DB/Kafkaテストは通常の単体CIでは明示的に有効化していないため、別の実行証跡が必要。
