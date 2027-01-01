# 初期のシステム構成

[Issue #6](https://github.com/netakiryosuke/retail-commerce-platform/issues/6) での PO・PL 共同設計を記録する。業務の正本は[業務フロー](BUSINESS_FLOW.md)。モノレポでローカル検証から始め、最終的に AWS へのデプロイまで行う。以下の責務と通信境界は合意済み。ディレクトリ名、バージョン、AWS 構成、実装順は候補とする。

## 責務と通信

実線は同期呼び出しと認証経路、破線は Kafka 経由のイベント、太線は信頼されたDB運用経路での商品・税率情報の一方向論理レプリケーションを示す。ブラウザは Spring API に直接接続しない。

```mermaid
flowchart LR
  C[顧客ブラウザ] --> W[顧客 EC / BFF]
  S[スタッフブラウザ] --> A[EC 管理 / BFF]
  S --> U[会員管理 / BFF]
  U -->|OIDC| K
  W -->|OIDC| K[Keycloak]
  A -->|OIDC| K
  C -->|認証リダイレクト・顧客 Realm| K
  S -->|認証リダイレクト・スタッフ Realm| K
  W --> E[EC]
  W --> M[会員]
  U --> M
  A --> E
  A --> P[商品マスタ]
  A --> I[在庫]
  A --> R[基幹売上・レポート]
  E --> M
  P --> PD[(商品DB)]
  E --> ED[(EC DB)]
  PD ==>|論理レプリケーション：必要な共通商品・税率のみ| ED
  E --> I
  E --> T[ポイント]
  E --> X[模擬 PSP]
  E -.->|Outbox| B[Kafka]
  B -.-> R
  B -.-> T
```

各業務サービスは独立した Spring Boot アプリとする。同期契約は REST と OpenAPI で公開範囲、権限、入力、失敗時の応答を定義する。商品マスタ→ECの共通商品・税率情報の論理レプリケーションは信頼されたDB運用経路に限定し、原価等は複製せずECランタイムはマスタDBへ接続しない。ECの注文計算では局所レプリカを利用し、在庫照会・引当は在庫APIを同期呼び出しする。確定原価の取得契約は #16・#19 で決める。

| サービス | 所有する情報と操作 |
| --- | --- |
| 商品マスタ | 実店舗も想定した事業会社の商品、SKU、原価、標準価格、共通カテゴリ、税率マスタ。EC 非販売品も登録できる。詳細は [#15](PRODUCT_PRICE_TAX_INVENTORY.md) |
| EC | 顧客向け販売情報（EC商品、価格、ささげ、代表SKU、EC独自カテゴリ）、公開・販売可否、カート、注文、出荷、返品、証憑。注文時の条件と売上・返品の確定情報を保持 |
| 在庫 | EC 販売用プールの SKU 数量、競合時も過剰販売を防ぐ引当と解除。倉庫・店舗在庫は対象外 |
| 会員 | 仮登録、直接本登録、本会員への昇格、会員状態、認証主体との対応。資格情報は Keycloak が管理 |
| ポイント | 残高、利用予約・解放、利用確定、獲得、返品時の返還・取消。負残高時は新規利用不可 |
| 模擬 PSP | 外部カード決済を模擬し、オーソリ、取消、売上確定、返金を扱う。実課金なし |
| 基幹 | 売上と返品を別取引で計上し、期間・商品・決済・税率別の集計や粗利を管理 UI に提供 |

### 注文から計上まで

- 未登録者は閲覧・カートまで。購入時に会員資格を確認し、ポイント利用予約（本会員のみ）と在庫引当を同期実行する。全額ポイントならカード処理を省く。必要なオーソリを含め、全条件が成立するまで注文を受け付けない。
- 出荷前取消ではオーソリを取り消し、在庫引当を解除する。EC は取消確定とポイント予約解放イベントの Outbox 保存を同一トランザクションで行い、ポイント Consumer が非同期で冪等に解放する。補償手順は #16・#17 で詰める。
- 注文単位の出荷確定では必要な capture の成功後に売上を確定する。途中失敗時の補償、結果不明時の照会・再試行は [#16](https://github.com/netakiryosuke/retail-commerce-platform/issues/16) で設計する。外部処理は EC の DB トランザクションに含まれない。
- EC は売上確定と Outbox へのイベント保存を同一トランザクションで行う。全返品・数量単位の部分返品も元の税率・原価を保持し、返金確定時に同様に記録する。返金重複の防止と証憑の再生成は [#18](https://github.com/netakiryosuke/retail-commerce-platform/issues/18)。
- EC 内の Infrastructure Producer が未送信分を定期的に Kafka トピックへ送り、確認後に送信済みにする。確認直後の障害でも再送され得る（[Transactional Outbox](https://docs.aws.amazon.com/prescriptive-guidance/latest/cloud-design-patterns/transactional-outbox.html)、at-least-once）。基幹は一意なイベント ID の処理記録と計上を同一トランザクションで確定する。ポイントも独立に重複を排除し、利用確定・支払額に応じた獲得、返品時の按分返還・獲得取消を行う（[#17](https://github.com/netakiryosuke/retail-commerce-platform/issues/17)）。
- 短期再試行後は失敗イベントを DLT に隔離し、滞留を監視する。DLT への移送失敗時も元の処理を完了扱いにせず、通知する。再処理でもイベント ID を維持し、別 ID で届いた同一取引の二重処理も取引単位の一意性で防ぐ。返品が売上に先着した場合は元取引を確認できるまで保留する。スキーマ、順序制御、監視と復旧手順は [#19](https://github.com/netakiryosuke/retail-commerce-platform/issues/19) で具体化する。

## 認証と認可

同一 Keycloak の顧客 Realm、スタッフ Realm、機械専用 `m2m` Realm を分離し、OAuth 2.0 / OIDC を使う。各 BFF は Auth.js の JWT Session を暗号化した HttpOnly Cookie で扱い、access token と refresh token をブラウザ JS や画面用セッション情報に渡さない。

| 経路 | 認証と制約 |
| --- | --- |
| BFF → Spring | 対象 API 向けの Keycloak 利用者 access token を Bearer で送る。Auth.js JWT と ID token は API で受け付けない。管理操作と顧客操作の権限を分離 |
| 匿名の商品閲覧 | 公開商品読み取り専用のサービス権限に限定 |
| Spring → Spring | `m2m` Realm の Client Credentials 専用 confidential client を接続用途別に分離。対象 API の単一 audience と完全一致 scope を付与し、利用者用の資格と分離 |

各 Spring API はリクエストごとに[署名・発行元・audience・期限](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)と権限を検証する。内部通信でも対象注文の所有者や操作可能な状態を確認する。呼出元が本人確認・認可を経て導いた会員 ID のみを業務入力として扱い、受信側でも呼出元の権限を検証する。

### M2M 共通認証契約（#284）

[PO 合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/284#issuecomment-8278101535) に基づく。接続用途ごとに confidential client を設け、Client Credentials（サービスアカウント）のみを許可する。ユーザー用 grant、ユーザー代理、token exchange は許可しない。公開入口から `m2m` Realm へのアクセスを許可しない。

| 接続用途 | client | audience（単一） | 操作権限 |
|---|---|---|---|
| EC backend → 模擬PSP | `ec-psp` | `psp-api` | [既存 PSP scope](PSP_M2M_SECURITY_PROPOSAL.md#3-既存scope変更しない) |
| 基幹 backend → 商品原価 | `core-product-cost` | `product-internal` | `core.cost.read`（UC31のみ） |
| EC backend → 在庫 | `ec-inventory`（#410 提案） | `inventory-api` | [既存 EC 在庫 scope](INVENTORY_API_ERD_USECASES.md#41-在庫認証境界の具体化案410poレビュー前)（初期 UC04 のみ、後続は段階付与） |

- 各 API は信頼済み環境設定で issuer（`m2m` Realm）、RS256、JWKS を固定し、署名、iss、exp、nbf（存在時）、access token 種別、対象 API の単一 audience（余分な値を含まない）、署名済み `azp` と `sub` の登録組を毎要求検証する。未設定・欠落・不正型・検証不能・他 issuer/client/subject/audience、ユーザー token、ID token、Auth.js JWT は拒否。未検証 token の値から接続先や鍵 URL を選択しない。
- 受信 API の固定 allowlist に登録した (issuer, client ID, service-account subject) の組とその用途・許可 scope を照合する。署名済み `scope` claim を空白区切りの完全一致で扱い、要求操作の scope 欠落、用途外 scope、role による代用、接頭辞・wildcard による権限昇格を拒否する。業務側は既存の Method Security と対象・状態の認可も維持する。
- M2M access token の寿命は最大5分。機械主体のログイン session/MFA はなく、PSP・商品原価を含め、毎要求の introspection や現在権限の IdP 照会は行わない。停止・権限剥奪前に発行された token が通常時に有効であり得るのは最大 TTL まで。緊急時には受信 API の該当 allowlist 登録を失効させ、既発行 token も拒否する（全稼働インスタンスに反映して確認）。他用途や利用者の資格に影響を広げない。
- issuer の実 URL、サービスアカウントの実 sub、secret と登録設定は環境で管理し、文書・ログに実値や秘密を置かない。実 Keycloak の発行結果で token 種別、claim 型・値、単一 audience、scope mapper、寿命、鍵 rotation を確認し、正例・誤 issuer/client/audience/subject/scope/種別/期限、撤回後 TTL と緊急 allowlist 失効の負例を検証してから有効化する。その他の接続用途の具体的 client ID 等は個別設計で確定する。

スタッフの機微操作はこの M2M 失効方針の対象外。既存の現行権限・MFA 確認を Security Filter で完了してから ApplicationService/業務 TX へ進める。EC 管理 BFF は staff Realm の専用 client `admin` を使用し、`member-admin` は流用しない。商品 API の対象 audience と操作 role は [商品詳細設計](PRODUCT_API_ERD_USECASES.md) に従う。商品・在庫・EC 複数 API 用の token 取得・保管は #63 で確定し、混合 audience や汎用 proxy は使わない。

顧客は Keycloak 登録・本人認証後、自分の仮登録または直接本登録を行う。会員 API は検証済みトークンから主体を取得し、入力された subject を信用しない。会員 DB の別テーブルで issuer と subject の組に一意制約を置き、内部 memberId（独自 UUID）に対応付ける。単一 Realm なら issuer は設定で固定できる。会員作成と紐付けは同一 DB トランザクションで行い、Application の Port を介して解決し、Member ドメインモデルに認証 ID を持ち込まない。

認証だけ成立した状態では購入できない。再試行時は既存の紐付けを確認し、二重登録を防ぐ。表示用の一意な会員コードだけでは認可しない。昇格後も ID・履歴・ポイントは継続する。不整合検出、退会・無効化、登録項目、Realm・client 配置、更新・失効、CSRF 対策と JWT 検証手順は [#14](https://github.com/netakiryosuke/retail-commerce-platform/issues/14) と各 API 設計で詰める。

## モノレポと品質確認

- `apps/storefront`、`apps/admin`、`apps/member-admin` は別々の Next.js アプリで、それぞれ BFF を兼ねる。EC 管理は商品マスタ・EC掲載商品・在庫の管理、出荷・返品・売上レポートを扱い、各対象APIのaudienceと操作権限を区別する。[会員管理](MEMBER_LIFECYCLE.md)は会員照会・代理退会を扱う。両管理アプリはスタッフ Realm を共有し、OIDC client・権限・認可境界を分ける。App Router の `app/` は Presentation、Server Actions は入力検証・認可と委譲に絞る。Application が画面向け処理と Port を定義し、Infrastructure が Port を実装して Spring API を呼ぶ。サーバー専用処理を Client Component に渡さない。単純な表示処理には専用の抽象層を増やさない。同一アプリ内の不要な REST、任意パスへの汎用プロキシは禁止する。
- MIT 参考例の [README](https://github.com/netakiryosuke/nextjs-ddd-sample/blob/main/README.md) と [AGENTS.md](https://github.com/netakiryosuke/nextjs-ddd-sample/blob/main/AGENTS.md) から認証境界、依存方向、テスト方針を取り入れる。UI/BFF は DB を持たず、Prisma や業務ドメインを移植しない。金額計算と状態遷移は業務サービスに集約する。
- Java モジュールは `com.netakiryosuke.<モジュール名>` を基本パッケージとし、Harness の `basePackage` にも同じ値を指定する。会員サービスでは `com.netakiryosuke.member` を使う。
- `services/<サービス名>/` に実装・OpenAPI・単体起動用 Compose を置く。各サービスに専用 PostgreSQL DB と接続ユーザーを割り当て、共有 DB・アプリによる他サービスDB直接参照を禁止する。商品マスタからEC DBへの必要情報の一方向同期だけは、[#15](PRODUCT_PRICE_TAX_INVENTORY.md)で定義した信頼されたDB運用経路を使用する（ECアプリへのマスタ接続権限は付与しない）。単体起動では HTTP 依存をモック化する（WireMock 候補）。`infra/local/` から全体を一括起動し、結合確認では実サービス、Keycloak、実 Kafka コンテナを使う。
- CI は Spring の単体・契約・結合テスト、Next.js の ESLint・型検査・ビルド・サーバー境界と認可テスト、Playwright E2E を段階導入する。[作業合意](../WORKING_AGREEMENT.md) に従い独立レビューを行う。Next.js 専用ハーネスは違反が繰り返された時点で規則化を検討する。

### 初期検証の候補

| 組み合わせ | 固定前の確認 |
| --- | --- |
| [Java 25 LTS](https://www.oracle.com/java/technologies/java-se-support-roadmap.html)、[Spring Boot 4.2.x](https://docs.spring.io/spring-boot/system-requirements.html) | Java 対応範囲内。Security・Kafka は [Boot の依存管理](https://docs.spring.io/spring-boot/appendix/dependency-versions/coordinates.html)に合わせる。Spring API Harness 0.6.0 は Maven Central 公開済み。会員サービスで採用済み |
| [Node.js 26 LTS](https://nodejs.org/en/about/previous-releases)、[Next.js 16.x](https://nextjs.org/support-policy) | [Node.js 最低要件](https://nextjs.org/docs/app/getting-started/installation)を満たす。[Auth.js v5](https://authjs.dev/getting-started/installation) はベータ版のため、[セッション](https://authjs.dev/concepts/session-strategies)・更新・ログアウトの結合試験と採用可否の PO 確認が必要 |
| [Keycloak 26.8.x](https://www.keycloak.org/downloads)、[PostgreSQL 17](https://www.postgresql.org/support/versioning/) | [対応 DB](https://www.keycloak.org/server/db) と照合。Realm 分離とプロキシ経由の issuer 一致を試験 |
| [Kafka 4.x](https://kafka.apache.org/downloads/)（KRaft） | Boot 管理のクライアントとの送受信・再送を確認し、AWS 候補の対応版とも照合 |

導入時に公式のサポート状況と脆弱性情報を再確認し、互換性を検証した修正版に固定する。

### 最小構成での検証範囲

新規開発では保守期間を長く取れる最新 LTS を候補とする。従来の Java 21・Node.js 24 に固定する依存要件は今回の検証範囲では見つからなかった。

- Spring（#22）では JDK 25.0.5.1・Maven 3.10.2・Spring Boot 4.2.0 の独立した最小構成で、Java 25 向けの `verify`（class major 69、Harness 0.6.0 の既定の `check` を含む）と実行可能 JAR の起動、HTTP 200 を確認した。
- 顧客 Web（#23）では Node.js 26.15.1・Next.js 16.5.3・React 19.3.1・next-auth 5.0.0-beta.32 で型検査、Webpack ビルド、起動に成功した。プロバイダー一覧と未認証セッションは HTTP 200 を返した。実 Keycloak でのログインは未検証。ESLint 10.17.0 の検査は通ったが、eslint-config-next 配下の一部プラグインの peer 依存範囲外のため、#23 で対応版を選ぶ。

### Spring API Harness の検証範囲

先行する独立レビューでは空のキャッシュから 0.6.0 を取得し、最小プロジェクトで Maven 3.10.2・JDK 25.0.5.1 の `check` と Java 21 向けの `verify`（class major 65）に成功した。既定では java 規約のみが実行され、spring・testing は SKIPPED だった。両規約を明示した違反例では `spring.jdbc-update-count` と `testing.no-discarded-assert-that` を検出し、ビルドが失敗した。

Java モジュールは Java 25 でコンパイルと検査を行い、[会員サービスの手順](../services/member/README.md)に合わせて Harness の全規約を対象とする。Java の全 ruleset、実効 POM、埋め込み SQL、SQL ファイル、OpenAPI 文書、PR の依存・設定差分を検査する。対象ファイルを必要とする Goal は導入時から実行する。適用可否は公式判定を使い、導入・更新時は違反例による検出と失敗終了、SKIPPED の理由を確認する。解析エラーを合格扱いしない。

## AWS への展開案

図のブラウザ通信は公開 HTTPS ALB を経由する。顧客・EC 管理・会員管理 Web の許可した操作と、両 Realm の [OIDC ログインに必要な経路](https://www.keycloak.org/server/reverseproxy)だけをホスト・パスで明示許可し、ほかは拒否する。`hostname-admin` だけでは Admin REST を遮断できない。Keycloak の Admin Console・Admin REST・管理ポート・health・metrics・不要な Realm への外部アクセスを入口とネットワークで遮断する。

BFF・Spring・Keycloak は private subnet の ECS/Fargate に置き、[Service Connect](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/service-connect.html) 等で VPC 内通信を行う。RDS・Kafka も非公開とし、Security Group で通信元とポートを限定する。全 Spring API はインターネットから直接到達できない構成とする。

公開操作を明示的に許可し、各 API でも認可する。将来のネイティブアプリは今回対象外だが、専用 BFF または限定した API Gateway を追加できるよう Web と EC API を分離する。

会員管理アプリの追加に伴い、#24 の AWS 構成案と費用は再試算が必要。Terraform で構築・リハーサル・破棄する案と常設案を比較する。アプリ停止後も ALB・MSK・NAT Gateway 等が残れば費用が発生し、[停止した RDS は原則 7 日後に自動起動する](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/USER_StopInstance.html)。MSK と自己管理 Kafka、DB 分離を維持したインスタンス共用、NAT と VPC エンドポイント、費用見積もり・予算上限・デモの起動停止を PO と決め、費用承認前は課金リソースを作成しない。

## 最初の実装順と受入条件案

| 順序 | 依存と受入条件 |
| --- | --- |
| 1. 開発基盤 | 版と Harness の互換性を確認し、単一 API を専用 DB・モックと起動できる。CI で契約と依存境界を検証できる |
| 2. 会員と販売の準備（並行） | 1 と #14 から本人仮登録と再試行を確認。Realm 取り違え、M2M 経由の他会員へのなりすまし、認証のみでの購入を拒否する。1 と #15 から公開品だけの匿名閲覧を確認し、最後の 1 点の競合引当は #16 の予約契約合意後に確認 |
| 3. 購入と出荷 | 2 と #16・#17 から購入、取消時の予約解放、出荷確定と Outbox 保存を確認。決済失敗時は売上が成立しない |
| 4. 計上と返品 | 3 と #19 から基幹停止中の売上を復旧後に再処理しても二重計上されないことを確認。#18 と合わせ、部分返品後の証憑・残高・純売上を照合 |
| 5. AWS 検証 | 費用と公開範囲の合意後に環境を再現し、顧客・スタッフのログイン成功、各 Realm の issuer・Discovery・JWKS の整合、購入から集計までの E2E を確認。上記の管理・監視経路、不要な Realm、全 Spring API への外部直接アクセスが拒否されることを試験 |
