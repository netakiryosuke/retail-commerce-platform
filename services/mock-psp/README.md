# 模擬 PSP の開発基盤

[Issue #71](https://github.com/netakiryosuke/retail-commerce-platform/issues/71) は独立起動までを扱います。[決済設計](../../docs/ORDER_PAYMENT_SHIPMENT.md) と [模擬 PSP 設計](../../docs/PSP_API_ERD_USECASES.md) の業務モデル・業務 API・決済処理は後続の承認済み契約に従い実装します。実カード番号・CVC・実課金・外部決済通信は扱いません。

JDK 25、Python 3、Docker Compose v2、Bash、curl、OpenSSL を用意し、このディレクトリで実行します。

```bash
./mvnw -B -ntp clean verify
./smoke.sh
./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.6.0:check-diff \
  -Dharness.repository="$(git rev-parse --show-toplevel)" \
  -Dharness.base="$(git rev-parse origin/main)" -Dharness.head="$(git rev-parse HEAD)"
```

[会員基盤と同じ検査手順](../member/README.md)で Harness 0.6.0 の全 Java 規約セット、ビルド、埋め込み SQL、マイグレーションを検査します。OpenAPI は対象追加時に有効化されます。既存他サービスの一時除外や差分承認はこの基盤に適用しません。FAIL・ERROR は未解決のまま合格扱いにせず、必要なら実際の検査結果に基づき Issue 上で承認を求めます。共通 CI のサービス選択対象追加は別途調整します。

## 単独起動

JAR をビルドしてから、同じシェルで実行します。

```bash
export DB_ADMIN_PASSWORD="$(openssl rand -hex 24)"
export MOCK_PSP_PASSWORD="$(openssl rand -hex 24)"
docker compose up -d --wait
curl -fsS http://127.0.0.1:8084/actuator/health
docker compose down
```

DB はホストに公開しません。Compose のプロジェクト固有ネットワーク・ボリュームと専用 DB `mock_psp`、非スーパーユーザーロール `mock_psp_app` を使用し、Flyway が専用スキーマを作成します。初期化後に既存ボリュームを再利用する際は初回と同じパスワードが必要です。資格情報はローカル専用であり他サービスや外部 PSP のものを使用しません。

HTTP 公開ポートの既定値はループバックの 8084、コンテナ内は 8080 で、状態のみのヘルスを返します。業務 API やその他のアクチュエータエンドポイントは公開しません。smoke.sh は別の一時 Compose プロジェクトで Flyway の適用履歴、専用 DB/ロール、権限、再起動、非公開範囲を確認して試験用ボリュームを片付けます。


## 内部オーソリ照会（#74 UC09/UC10）

`AuthorizationApplicationService` は未公開の内部スライスとして商店範囲で試行検索・単一照会を行い、読み取り専用REPEATABLE READの同一TXで検索の複数SELECTも同じスナップショットから取得し、Domainの予定結果・固定期限を実効状態として計算します。行ロック・保存は行わず、期限・実効状態の永続化は次回の変更TXが担当します。検索0件は未観測であって未実行保証ではありません。HTTP、外部PSP、実課金、認可の代替は追加しません。将来の公開入口では検証済みSecurityContext・Method Security・対象scopeから商店を取得する契約（#234）を適用します。UC08のopaque確認token認証、鍵供給/版、UC19発行と外部試行の冪等性は未確定の実装詳細が必要なため後続です。内部メソッドへの商店範囲は現在の未公開スライスでのみ使用し、HTTPから商店を入力させません。
