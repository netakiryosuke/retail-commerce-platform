# 在庫の開発基盤

[設計書](../../docs/PRODUCT_PRICE_TAX_INVENTORY.md) のうち #49 は単体起動までを扱います。業務テーブル・業務 API・他サービス接続はありません。

JDK 25、Python 3、Docker Compose v2、Bash、curl、OpenSSL を用意し、このディレクトリで実行します。

```bash
./mvnw -B -ntp clean verify
./smoke.sh
export DB_ADMIN_PASSWORD="$(openssl rand -hex 24)"
export INVENTORY_PASSWORD="$(openssl rand -hex 24)"
docker compose up -d --wait
curl -fsS http://127.0.0.1:8083/actuator/health
docker compose down
```

DB はホストに公開しません。専用 DB `inventory` とロール `inventory_app` を初期化し、Flyway が専用スキーマを作成します。既存ボリュームの再利用には初回と同じパスワードが必要です。ヘルスはループバック限定で状態のみを返します。smoke.sh は別の一時環境で適用履歴・権限・再起動・非公開範囲を確認し、試験用ボリュームを片付けます。

[会員基盤と同じ検査手順](../member/README.md)で Harness 0.7.0 の全 Java 規約セット、ビルド、埋め込み SQL、マイグレーションを検査します。OpenAPI は対象追加時に有効化されます。

[一時除外 #68](https://github.com/netakiryosuke/retail-commerce-platform/issues/68) は業務 Domain が未作成の間の `layered.domain-dependency` だけです。#52 と同じ PR で POM のこの除外を削除し、実際の Domain が検出されること、一時コピーで Domain から Infrastructure への依存が FAIL になること、元のコードで全規約の検査が通ることを確認してからマージします。

差分検査は完全な Git 履歴で以下を実行します。

```bash
./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.7.0:check-diff \
  -Dharness.repository="$(git rev-parse --show-toplevel)" \
  -Dharness.base="$(git rev-parse origin/main)" -Dharness.head="$(git rev-parse HEAD)"
```

## Framework HTTPエラー（#228）

通常のMVC例外は `presentation.GlobalExceptionHandler`（`@RestControllerAdvice`）に集約し、MVC外のServlet error dispatchだけを `presentation.ServletErrorController` で処理する。両経路の応答を [共通Problem Details契約](../../docs/api/PROBLEM_DETAILS.md) に統一する。未定義URLの404、非対応methodの405とAllow、その他のframework statusを維持し、固定detail・発生ごとのUUIDv4 instance・独立した相関IDを返す。任意の入力・生例外・URLを返さない。この変更は業務APIや認証経路を追加しない。

現段階ではSpring Security未導入のため、直接のHTTP REQUEST `/error` は既存の安全なfallback（500）、Servlet ERROR dispatchは元statusを返す。認証導入時は通常REQUESTの認可を維持する。SecurityFilterChainがERROR dispatchを拒否して元statusを上書きする場合だけ、DispatcherType.ERRORかつ正確な`/error`に限り例外処理を通す（直接REQUESTや他パスの認可を緩めず、`/error`の全面permitAllやfilter除外はしない）。その際に認証付き実HTTPで直接要求の拒否、正常に認可された経路のERROR dispatch、他のERROR/通常経路の拒否、元status・ヘッダー・機微情報非露出を検証する。本PRではSecurity設定を追加しない。

運用監視のActuator `/actuator/health` は既存の状態応答（200 `{"status":"UP"}`、DB障害時503 `{"status":"DOWN"}`）をそのまま維持する。HTTP結合試験ではテスト専用FilterのsendErrorによる実Servlet ERROR dispatchと、通常MVC例外を区別して確認する。既存health/smokeも維持する。
