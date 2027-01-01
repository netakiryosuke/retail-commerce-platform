# 会員サービスの開発基盤

[Issue #22](https://github.com/netakiryosuke/retail-commerce-platform/issues/22) の範囲は起動と死活確認まで。[会員設計](../../docs/MEMBER_LIFECYCLE.md) の A（#29）では登録と昇格の内部処理までを扱う。

`RegistrationService` は本人認証・メール確認済みの主体を前提に、会員と登録時の同意、認証対応を同じトランザクションで保存する。会員コードは内部 ID と別にランダムな UUID を発行し、コード衝突だけを最大3回まで試行する。同一主体の競合は全体をロールバックする。Keycloak での検証は #30、HTTP API、再送の冪等結果と同意変更は #31 で接続する。

## CI と同じ確認

完全な Git 履歴、Linux、JDK 25、Python 3.9 以上、tar、gzip、Bash、OpenSSL、curl、Docker Compose v2（検証版 2.40.3）を使用する。以下は `services/member` で実行する。初回は Maven Central、GitHub Releases、PyPI、Docker Hub に接続する。厳しい umask の環境では、秘密値を含まない `init.sql` がコンテナの postgres ユーザーから読めることを確認する。

```bash
./mvnw -B -ntp clean verify
./smoke.sh
./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.7.0:check-diff \
  -Dharness.repository="$(git rev-parse --show-toplevel)" \
  -Dharness.base="$(git rev-parse origin/main)" -Dharness.head="$(git rev-parse HEAD)"
```

- Maven Wrapper 3.4.0 は Maven 3.10.3 の SHA-256 を検証する。Spring Boot 4.2.1 のテストでは DB 接続失敗を模擬し、実 HTTP で 503 と詳細非表示を検証する。
- smoke.sh は一時的な Compose プロジェクトで実 DB、再起動前後のヘルスと Flyway の適用履歴、非スーパーユーザー、ヘルス応答と管理情報の非公開を確認し、専用ボリュームごと片付ける。試験時のみ DB をループバックの動的ポートで公開し、`RegistrationIT` を同じ DB に接続して並行登録・ロールバック・昇格を確認する。

## 規約の適用範囲

[Harness 0.7.0](https://github.com/netakiryosuke/spring-api-harness/blob/v0.7.0/README.md) の `check` で java、java-quality、spring、testing、layered、ddd を選択する。
[パッケージ規約](https://github.com/netakiryosuke/spring-api-harness/blob/v0.7.0/docs/architecture.md)に合わせ、`com.netakiryosuke.member` 配下の Domain に entity・valueobject・repository、Application に service・port・port.contract を置く。認証・認可の横断責務はトップレベルの security に置く。
Repository は Spring Data 形式の `findById`、`findByIssuerAndSubject`、`save` などを公開し、実装は JDBC を使う。版 0 は同意を含む新規登録、既存会員は版と会員コードが一致する仮会員の昇格に限る。

登録時の規約版・同意日時・販促選択は登録の証跡として会員と一緒に保存し、昇格で書き換えない。後日の販促設定変更は別に扱う。`JdbcMemberRepository` が会員集約の保存順と復元を担い、`MemberDao` と `ConsentDao` が各テーブルの SQL を扱う。保存結果は同一トランザクションで再取得し、登録時の同意や DB の時刻精度を反映する。
Domain の独立集約 `MemberIdentityLink` は発行者・主体の組と会員 ID の紐付けを保持し、`MemberIdentityLinkRepository` が同じ DB に永続化する。検証済み主体の入力契約 `AuthenticatedIdentity` は security に置き、Repository と DAO の実装は Infrastructure に置く。#29 では Application Service の引数で受け取り、トークンの検証・外部通信は行わない。#31 で Spring Security が検証した SecurityContext の主体を `AuthenticatedIdentityProvider` から取得する。認証を迂回する仮の本番 Bean は設けない。会員集約と `MemberRepository` は issuer・subject に依存せず、認証基盤を替えても会員 ID を維持する。

`verify` で [公式 SQL 検査](https://github.com/netakiryosuke/spring-api-harness/blob/v0.7.0/docs/resource-checks.md) も PostgreSQL 方言で実行する。初回と clean 後は Harness が CPython 3.12.16 と SQLFluff 4.5.0 をハッシュ検証して取得する。取得先に接続できない場合は同版の SQLFluff が入った Python を `-Dharness.python=/絶対パス/python` で指定できる。

- `check-java-sql` は main の JDBC 呼び出しを検査する。テスト Java と smoke.sh の SQL は抽出対象外で、実 DB で検証する。単体試験は対象型、結合試験はトランザクション境界の RegistrationService と同じパッケージに置く。
- `check-resources` は Flyway の SQL を検査する。migration を追加するときは pom.xml の migrations の files にも追加する。smoke.sh が migration 配下の SQL と OpenAPI ディレクトリの実ファイルをそれぞれ POM の対象一覧と照合する。差異があれば Compose 起動前に停止する。
- 各 Goal の FAIL・ERROR でビルドを停止する。適用可否は Harness に委ね、固定の規約数や SKIPPED 一覧を別実装で照合しない。実行した Goal と対象は Maven ログと `target/spring-api-harness/*.sarif` で確認する。Java・実効 POM・SQL の規約違反に対する例外承認や規約の無効化はない。差分検査では初期の検査設定整備に伴う変更18件のみ、[Issue #44 の承認](https://github.com/netakiryosuke/retail-commerce-platform/issues/44#issuecomment-8193532211)に基づく指紋限定の例外を使用する。
- `catalog` で規約一覧を生成し、dependencies のうち実効 POM は `check-build` で Boot の依存管理を要求する。直接依存はすべて Boot 管理下で、独自の版プロパティを強制する座標はない。
- [差分検査](https://github.com/netakiryosuke/spring-api-harness/blob/v0.7.0/docs/ci-governance.md) の `check-diff` はコミット後に実行する。ローカルでは事前に origin/main を更新し、CI では PR イベントの base/head の完全な SHA を使う。依存・ビルド・検査範囲・CI 変更の指摘は [作業合意](../../WORKING_AGREEMENT.md) に従って扱う。
- OpenAPI は `src/main/openapi/openapi.yaml` の単一文書とする。0.7.0 は空の files を ERROR とするため、ディレクトリ作成時に Maven プロファイルで検査を開始する。文書がない現段階では実行されない。導入時は Node.js 26.15.1 で次の準備を verify の前に行う。CI も同じ条件で導入する。

```bash
tools="$(mktemp -d)"
npm install --prefix "$tools" --ignore-scripts @stoplight/spectral-cli@6.17.1
export MAVEN_ARGS="-Dharness.spectralPackage=$tools/node_modules/@stoplight/spectral-cli/package.json"
```

## 手元で起動を維持する

ビルド後に同じシェルで実行する。パスワードはローカル専用。ログやファイルに残さず、外部サービスの資格情報を使用しない。

```bash
export DB_ADMIN_PASSWORD="$(openssl rand -hex 24)"
export MEMBER_PASSWORD="$(openssl rand -hex 24)"
docker compose up -d --wait
curl -fsS http://127.0.0.1:8080/actuator/health
```

正常時は HTTP 200 と `{"status":"UP"}` を返す。DB のポートは公開しない。停止は `docker compose down`。既存データを再利用するときは同じ認証情報が必要。ローカル DB を破棄してよい場合だけ `docker compose down -v` を使う。JAR を再ビルドしたらコンテナを再作成する。

初期化時だけ `init.sql` で専用ロールを作る。以降は Flyway が起動時に `src/main/resources/db/migration/V<連番>__<説明>.sql` を適用する。履歴と会員テーブルは専用 DB の public に置く。V1 が作った空の member スキーマは V2 で削除する。中にオブジェクトがあれば RESTRICT で停止する。適用済み SQL は編集せず、修正も次の版に追加する。

## 版の更新時

[Spring](https://spring.io/security/)・[PostgreSQL](https://www.postgresql.org/support/security/17/)・[Maven](https://maven.apache.org/security.html) の修正情報と OSV を確認し、CI の Temurin 25.0.5.1+2 と Compose の JRE・PostgreSQL 17.12 のダイジェストを更新する。ビルド用プラグインの依存上書きは [Plexus Utils](https://github.com/advisories/GHSA-6fmv-xxpf-w3cw) と [Commons Lang](https://github.com/advisories/GHSA-j288-q9x7-2f5v) の修正版を使うため。上流更新時に解決版を再確認する。

## #31 本人会員照会の実装候補

最初の追加範囲は顧客本人の `GET /members/{memberId}`（UC04/13）。署名済みの顧客access tokenをSpring Resource Serverで検証し、既存#30と同じcustomer Realm・RS256・`member-api` audience・`storefront` client・`Bearer` type・時刻条件・有効なsid、`openid email` scopeを要求する。WebルートとApplicationServiceのMethod Securityの両方で設計の `member.read` scopeを要求する。スタッフ/M2Mの経路はまだ許可しない。既存#190のAuth.js側はopenid/emailを要求するため、実Keycloakでmember.readが承認済み#115の要件どおり発行されることを確認する必要がある。権限不足は認可を緩和せず403とする。必要なKeycloak/BFF scope設定は別の承認済み変更で整合する。

- `member.security.customer.issuer` は信頼済み設定のcustomer Realm URL。設定なしの単体基盤ではhealthだけを許可し、本人APIを登録しない。外部HTTP issuer、別Realm、任意のqueryや資格情報を拒否する。開発時のloopback HTTP以外はHTTPS。JWKSとUserInfo URLをその固定設定から導出し、token中のURLや未検証issuerからHTTP送信先を作らない。外部リダイレクトを追跡しない。
- Keycloakの現在のUserInfoを検証済みaccess tokenで照会し、subject一致と現在の確認済メールを要求する（Keycloak実装はセッション・ユーザー有効状態を確認する）。古いJWTのメールclaimだけで認可しない。現在無効/確認未済は403、依存照会不能・応答不整合は503。UserInfoの生レスポンス・生tokenは返さない。設定値・IdP応答・認証主体やメールを例外のcause経由でも漏らさないため、固定の安全な例外へ変換する際は元のcauseを保持しない。実Keycloakとの構成/claim/失効の統合確認が必要。
- `MemberApplicationService` は状態を持たない通常のsingleton `@Service` とする。Spring Securityは署名/期限/issuer/audience/client/scopeと保護GETの正規UUIDを検証した後、DB TX前に現在資格・確認済みメールをIdPへ1回だけ照会する。確認済み認証情報を当該リクエストのSecurityContextに保持し、終了時に復元/破棄する。各ApplicationService公開メソッドはその認証情報と権限をMethod Securityで要求し、通常の`@Transactional(readOnly=true, isolation=REPEATABLE_READ)`内で本人のIdentityLinkとMember/同意を再照合する。依存障害を成功させず、別リクエストの会員情報やメールは再利用しない。IdP判定の時点はリクエスト認証時であり、旧候補の会員照会とメール照会の間の2回目IdP照会によるmidpoint失効拒否とは異なる。認証時点後の失効は次の保護リクエストで再確認して拒否する（実Keycloakの検証は別途必要）。本人のIdentityLinkで解決したmemberIdだけを参照し、未登録/他人への照会を同じ404にする。ETagと許可済みのMember表現をControllerで組み立て、共有cacheを禁止する。withdrawalPendingは現時点で未実装の退会調整表に依存しないためfalseとし、#33の実退会状態を導入する際には本人照会の拒否条件も同時に整合する。
- 本候補でPOST/PATCHや既存RegistrationServiceの外部公開は行わない。登録/直接本登録/昇格の認可・承認済み冪等記録・サーバー規約同意時刻、プロフィール/販促同意履歴と版付きDB更新、失敗時の原子性と退会競合は後続sliceで実装する。#31全体の受入とはしない。
- POM候補: Spring Boot管理の `spring-boot-starter-security-oauth2-resource-server` 新規依存のみ。check-diffの正確なfingerprintと必要なPO承認が得られるまでマージしない。既存台帳・CI・V1〜V3は変更していない。
- `MemberRestControllerTest` は組み立てた実RSA署名token、loopback専用JWK/UserInfo fixture、プロキシ化されたApplicationServiceと既存Repository境界を通常のJUnitで確認する。DBの実永続化・実Keycloakの統合試験は後続の検証に必要。

## V4：登録・昇格・更新の成功結果記録（#31/#299）

V4で成功結果だけの `idempotency_records` を追加する。既存 V1–V3 は不変。主体・操作・キーの照合値で保存済み結果を取得し、会員の書込みTX内で一度だけ記録する。新規記録の有効期間は確定時刻から7日固定、会員ID・成功時版・鍵版・入力照合値を保持し、PII本文は保存しない。HMAC供給、現在認可・再送判断、PATCH原入力の束縛、期限切れ限定運用権限での削除は後続のUC/運用実装で扱う。この差分は公開APIを追加しない。

CIの使い捨てCompose DBで接続先・役割・V1–V4・ランダム目印を全接続で照合した上で、成功記録の復元・重複・ロールバック・DB制約を検証する。専用目印のない通常DBでは試験を実行しない。
