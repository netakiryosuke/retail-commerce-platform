# 模擬 PSP の開発基盤

[Issue #71](https://github.com/netakiryosuke/retail-commerce-platform/issues/71) は独立起動までを扱います。[決済設計](../../docs/ORDER_PAYMENT_SHIPMENT.md) と [模擬 PSP 設計](../../docs/PSP_API_ERD_USECASES.md) の業務モデル・業務 API・決済処理は後続の承認済み契約に従い実装します。実カード番号・CVC・実課金・外部決済通信は扱いません。

JDK 25、Python 3、Docker Compose v2、Bash、curl、OpenSSL を用意し、このディレクトリで実行します。

```bash
./mvnw -B -ntp clean verify
./smoke.sh
./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.7.0:check-diff \
  -Dharness.repository="$(git rev-parse --show-toplevel)" \
  -Dharness.base="$(git rev-parse origin/main)" -Dharness.head="$(git rev-parse HEAD)"
```

[会員基盤と同じ検査手順](../member/README.md)で Harness 0.7.0 の全 Java 規約セット、ビルド、埋め込み SQL、マイグレーションを検査します。OpenAPI は対象追加時に有効化されます。既存他サービスの一時除外や差分承認はこの基盤に適用しません。FAIL・ERROR は未解決のまま合格扱いにせず、必要なら実際の検査結果に基づき Issue 上で承認を求めます。共通 CI のサービス選択対象追加は別途調整します。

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

## M2M認可・オーソリ照会（UC09/10）

既定では機械認証を無効化し、GETヘルス以外のHTTPパスを拒否する。業務HTTP APIは未実装。承認済み [M2M契約](../../docs/PSP_M2M_SECURITY_PROPOSAL.md) に従い、実環境の認証設定は `PSP_SECURITY_ENABLED`、`PSP_SECURITY_ISSUER`、`PSP_SECURITY_JWK_SET_URI`、`PSP_SECURITY_SUBJECT`、`PSP_SECURITY_MERCHANT_ID` で環境から管理する。issuerは `/realms/m2m` の信頼済み正確なURLとし、HTTPSを使用する（隔離されたループバック試験だけHTTP可）。登録無効化は全インスタンスの設定を無効化して再起動し、既発行tokenが拒否されることを確認する。

UC09/10は認証済み商店、操作scope、exact検索を強制する。参照時刻から実効状態を計算するだけで、DBや確認tokenを変更しない。実Keycloakでの発行token種別・claim・mapper・鍵rotation・失効検証は有効化前に必要。
