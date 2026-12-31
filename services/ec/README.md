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

## #106 Outbox の業務接続候補（未起動）

`application.outbox.OrderEvent` は共有v1の許可項目だけを型付きで扱う業務接続用の契約であり、業務Domain集約ではない。注文・会員・出荷等の正本UUID参照、新規v7 eventId、UTC時刻、安全整数、合計・送料・ポイント・文字境界を照合する。新規EC発行の業務キーは成立・取消ではorderId、出荷ではshipmentId、金融返品ではreturnIdから生成する。既存wireの不透明キー契約・fixtureは変更しない。取消のcancellationId・correlationId・eventIdは永続化済みの正本操作から受け取り、配信回復では生成しない。名称はマスタの確定値、相関IDや操作識別子は非PIIの元システム値とする。配送先/顧客名/原価/PAN/CVC等の任意JSONフィールドを受け付けない。

`OrderEventOutbox` のJDBC実装はEC書込TXを必須とし、実注文行を排他・会員照合して後続順序と元出荷参照を検証する。同じ確定eventId・業務キー・sequence・JSONの完全重複だけを冪等に扱い、内容不一致は失敗する。配信コードは短いREQUIRES_NEW TXで処理権を発行、固定topic/注文IDキーでACKを待ち、現在の処理権でのみ送信済みに更新する。異常時は同じ保存済みJSONを再送し、先行未送信を追い越さない。Kafkaクライアントとの接続はACK確認を必須とするポートで分離している。

**この候補では実運用のBean・定期処理・Kafkaクライアント依存・本番migrationを登録していない。** #76の実注文表 `ec.ec_orders(id UUID PK)` が作られてから、その表と同時か後の番号のFlyway migrationに `ec.outbox_events(order_id UUID NOT NULL REFERENCES ec.ec_orders(id))` を追加する。隔離検証枝 `wip/dot-106-ec-outbox` の候補SQLの列・CHECK・UNIQUE・索引を再利用し、FKと正本の実テーブルを同時に検証する。既存のV1を書き換えず、確定migrationをPOMの既存Harness検査対象へ登録し、smokeで適用履歴とスキーマを確認する。この物理整備は#76の注文成立TXで必要だが、現在の#106設計・配信部品を#76に依存させない。

#76以降の業務PRで、元注文ロック・会員/操作/金額/版/元明細の正本照合・認可・監査、安定したcancel操作IDとイベント採番を実装し、注文成立/取消/出荷/金融返品の元業務確定と必ず同一TXでappendすること。回復ジョブは注文側の確定済み結果を再使用し、旧注文状態や返品配賦の検証なしにこのポート単独で業務確定を行わない。禁止データを自由文字列へ混入させないことも呼出元の正本参照と検査で保証する。

具体的なKafkaクライアントの実運用Beanは、既存隔離検証枝のProducer設定（acks=all・idempotence・期限設定）を元に、`org.apache.kafka:kafka-clients` の本番依存追加をHarness差分検査して必要なPO承認を得てから実装・登録する。DB claim/ack/retryのSpring TXプロキシを明示設定し、実際の非公開Kafka接続・認可と実DB/Kafka試験を通すまではワーカーを有効化しない。#106単体の候補をもって業務発行・外部キーの受入を完了とはしない。
