# 商品マスタの開発基盤

[設計書](../../docs/PRODUCT_PRICE_TAX_INVENTORY.md) のうち #47 は単体起動までを扱います。業務テーブル・業務 API・他サービス接続はありません。

JDK 25、Python 3、Docker Compose v2、Bash、curl、OpenSSL を用意し、このディレクトリで実行します。

```bash
./mvnw -B -ntp clean verify
./smoke.sh
export DB_ADMIN_PASSWORD="$(openssl rand -hex 24)"
export PRODUCT_MASTER_PASSWORD="$(openssl rand -hex 24)"
docker compose up -d --wait
curl -fsS http://127.0.0.1:8081/actuator/health
docker compose down
```

DB はホストに公開しません。専用 DB `product_master` とロール `product_master_app` を初期化し、Flyway が専用スキーマを作成します。既存ボリュームの再利用には初回と同じパスワードが必要です。ヘルスはループバック限定で状態のみを返します。smoke.sh は別の一時環境で適用履歴・権限・再起動・非公開範囲を確認し、試験用ボリュームを片付けます。

[会員基盤と同じ検査手順](../member/README.md)で Harness 0.6.0 の全 Java 規約セット、ビルド、埋め込み SQL、マイグレーションを検査します。OpenAPI は対象追加時に有効化されます。

[一時除外 #68](https://github.com/netakiryosuke/retail-commerce-platform/issues/68) は業務 Domain が未作成の間の `layered.domain-dependency` だけです。#50 と同じ PR で POM のこの除外を削除し、実際の Domain が検出されること、一時コピーで Domain から Infrastructure への依存が FAIL になること、元のコードで全規約の検査が通ることを確認してからマージします。

差分検査は完全な Git 履歴で以下を実行します。

```bash
./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.6.0:check-diff \
  -Dharness.repository="$(git rev-parse --show-toplevel)" \
  -Dharness.base="$(git rev-parse origin/main)" -Dharness.head="$(git rev-parse HEAD)"
```

## 商品・SKUの内部照会（#50）

UC02 / UC07 を `ProductApplicationService` で実装し、商品集約と所属SKUの参照を同じRepositoryから行います。まだHTTP APIには接続せず、公開時には操作別Method Security（在庫M2Mは子SKUの所属確認のみ）と共通Problem Details契約を適用します。存在しない親・SKUは同じ固定例外とし、原価の取得や書込処理はこのスライスに含めません。
