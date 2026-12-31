# 商品マスタの開発基盤

[設計書](../../docs/PRODUCT_PRICE_TAX_INVENTORY.md) のうち #47 は単体起動までを扱います。業務テーブル・業務 API・他サービス接続はありません。

JDK 25、Python 3、Docker Compose v2、Bash、curl、OpenSSL を用意し、このディレクトリで実行します。

```bash
./mvnw -B -ntp clean verify
./smoke.sh
export DB_ADMIN_PASSWORD="$(openssl rand -hex 24)"
export PRODUCT_MASTER_PASSWORD="$(openssl rand -hex 24)"
export PRODUCT_MASTER_OWNER_PASSWORD="$(openssl rand -hex 24)"
export PRODUCT_MASTER_CLEANUP_PASSWORD="$(openssl rand -hex 24)"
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


## V3：監査・冪等記録の物理前提

[承認済み永続化設計](../../docs/PRODUCT_MUTATION_STORAGE.md)のV3では、商品6表・新規監査/冪等表の所有をmigration専用 `product_master_owner` に分離します。Composeの `product-master-migrate` はowner資格情報でFlywayを先に実行する非Web one-shot、正常終了後だけruntimeが起動します。runtimeにはapp資格情報のみを渡し、Flywayを無効化します。cleanup資格情報は専用運用処理だけに渡します。秘密値をコード・ログへ含めません。

新規使い捨てDBは上記3パスワードで初期化します。既存データのある旧volumeではinit.sqlが再実行されないため、そのまま起動しません。承認済み運用移行として、全アプリ停止・バックアップ/復元手順確認後、管理者が対象DBの所有者・既存V1/V2履歴チェックサム・既存6表/スキーマ・既存ロールACLを確認し、次の対象だけを一つの管理TXで移行します。未知のオブジェクト/ロールmembershipがあれば中断し、包括的なREASSIGN OWNEDやvolume削除を行わないこと。

- owner/cleanupを管理された新規資格情報で作成（非superuser、CREATEDB/CREATEROLE/REPLICATION/BYPASSRLSなし、相互membershipなし）。
- product_master専用DB、product_master schema、既存6表、public.flyway_schema_historyの所有者をproduct_master_ownerへ変更する。表の索引は自動追随する。
- PUBLIC/app/cleanupからDB CREATE/TEMP・public schema CREATE・旧appの所有者権限/不要ACL・default privilegeを除去。DB CONNECTと承認済みの利用権限だけを残し、ownerにpublic schema USAGE/CREATEを付与。
- ownerで既存Flyway履歴・V1/V2 checksumを検証してV3へ進む。V3は期待所有者と既存6表/履歴を検査し、失敗時はruntimeを再開しない。旧appに所有権を戻す運用は行わない。

CIの使い捨てComposeではrole別ACL・キー版/operation制約・成功/失効/CSV除外のcleanupを実DBで確認します。既存実DBの移行は別途実行承認が必要です。HMACの実鍵供給・Javaアダプタ・更新UCは後続であり、このV3だけでは業務書込を公開しません。
