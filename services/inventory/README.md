# 在庫の開発基盤

[設計書](../../docs/PRODUCT_PRICE_TAX_INVENTORY.md) のうち #49 は単体起動までを扱います。業務 API・他サービス接続はありません。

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

## #52 在庫残高・調整履歴の永続化前提

[承認済み在庫の物理設計](../../docs/INVENTORY_API_ERD_USECASES.md#3-物理erd候補) に従いV2でSKU残高と調整履歴の二表のみを作成する。V1は変更せず、商品マスタへの外部FKや引当済数・販売可能数の保存列は作成しない。数量、版、調整種別・調整前後の範囲、監査文字数、同一DB内FK・索引を維持する。UC06向けの調整履歴のRepositoryは読取だけで、公開ApplicationServiceやHTTPは未実装。履歴を追記する経路は残高更新・冪等確定の同一TX、調整の有効引当の集計は#56の予約データと同じSKUロックが必要なため本候補から除外する。引当量0を仮定してInventoryを復元する実装は行わない。DB owner権限を使った履歴不変の保証も本候補の範囲外であり、後続の書込み経路と運用権限で確定する。

smoke.shはランダムな専用Compose projectの実名・所有ラベルとDB専用volume/networkを照合する。新規空DBのFlyway履歴・role/schema/IP/portを同一psql接続で確認して試験専用マーカーを設定し、SQL制約試験はその後も接続実体を照合してrollbackする。Linux GitHub ActionsのJDBC試験は同じ使い捨てDBのプライベートIPv4へ接続し、全物理接続でDB・role・schema・実IP/port・Flyway履歴とマーカーを確認する。通常DBや既存ボリュームでこの試験を行わない。

## EC M2M認証境界の隔離検証（#410）

既定では `inventory.security.ec-m2m.enabled=false`、業務HTTPは未公開（GET health のみ匿名）です。有効化は信頼済み環境の固定 `issuer`（`/realms/m2m`）と `subjects` allowlist を設定して行い、JWKSはそのissuerの固定certs pathのみを利用します。空allowlistまたは無効化は拒否にフォールバックします。緊急失効時には全インスタンスの設定を更新して再起動・拒否を確認します。実主体や秘密値はこのリポジトリに保存しません。スタッフ認証と業務APIは別途実装します。

通常JUnit/HTTP試験に加え、`InventoryKeycloakFixtureIntegrationTest` は明示opt-inの**使い捨て合成Keycloakのみ**を対象とします。#205固定版の隔離ローカルKeycloakのm2m Realmで正規Client Credentials tokenを新規取得し、同じ実験用issuerの別client、別audience、別scopeの正常発行tokenも用意します。既存の利用者・運用Realm、実トークン、実資格情報を使用しないこと。試験は次の環境変数から合成fixtureだけを読みます（issuerは `http://127.0.0.1:<port>/realms/m2m` 限定、token/subjectはログ出力しません）。

- `INVENTORY_KEYCLOAK_FIXTURE=true`
- `INVENTORY_KEYCLOAK_FIXTURE_ISSUER`、`INVENTORY_KEYCLOAK_FIXTURE_SUBJECT`
- `INVENTORY_KEYCLOAK_FIXTURE_ACCESS_TOKEN`
- `INVENTORY_KEYCLOAK_FIXTURE_OTHER_CLIENT_TOKEN`、`INVENTORY_KEYCLOAK_FIXTURE_OTHER_AUDIENCE_TOKEN`、`INVENTORY_KEYCLOAK_FIXTURE_OTHER_SCOPE_TOKEN`

実署名・固定JWKS・用途別tokenの拒否・allowlist削除を検証します。既存環境に対する設定変更・鍵更新を行う試験ではありません。鍵更新、別issuer、期限境界等の実Keycloak試験は同じ使い捨て環境で後続の検証ゲートとして実施し、未実測を完了扱いしません。
