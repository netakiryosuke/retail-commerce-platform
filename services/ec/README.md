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

## #106 Outbox の検証候補（業務未実装・本番無効）

この差分は **検証用テストソース/リソースだけ** に配置する。ECアプリのSpring Bean、スケジューラ、業務ポート、Flyway本番migration、Kafka実行時依存を追加しない。設定を渡しても実サービスでは起動できない。候補SQLは独立したHarness検査executionに登録し、既存の本番migration検査は変更しない。

- 短いDB処理権と先行未送信による順序制御、ACK後の処理権照合、最大256秒の指数backoff、固定topic・注文IDキー、同じ保存JSONの再送を、使い捨てDB/Kafka上で検証する。
- 期限切れ旧ワーカーによるKafka重複はあり得るため、Consumerの冪等性を必要とする。未送信件数・最古時刻の監視候補も検証用コードに保持する。
- 実DB/Kafka試験は `bash outbox-validation.sh` で専用のループバックコンテナを生成して行う（JDK25、Maven wrapper、Docker、OpenSSL、Python3が必要）。固定名の既存コンテナ・既存volume・共有Kafkaを使用しない。DB接続前のURL制約、ランダムなDB識別子とKafka cluster IDを移行/送信前に照合する。テスト間のDB初期化は専用fixtureに限定する。通常の単体CIでは外部fixtureを起動しない。
- POM候補の変更は `kafka-clients` のテスト依存と候補SQLのHarness検査登録のみ。差分検査fingerprintの確認・必要なPO例外承認前はマージしない。

**未解決の実装・品質条件:** 設計のorder_id外部キーと実注文ロック、業務TXとの原子的な書込、型付きイベントの共有schema・正本ID・時刻・金額/ポイント・業務キー・PIIなしの検証、取消操作の安定したID、実認可/監査、正式マイグレーション/起動設定/資格・全CIを満たしてから業務ソースへ昇格する。この候補では業務イベントを発行せず、#106の受入条件を満たしたとは扱わない。
