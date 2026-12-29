# 顧客向けストアフロント

[Issue #23](https://github.com/netakiryosuke/retail-commerce-platform/issues/23) の単独起動用ページ。Node.js 26.15.1 LTS（同梱 npm 11.21.3）で `apps/storefront` から実行する。環境変数、DB、Spring、Keycloak は不要。

```sh
npm ci
npm run dev
```

http://127.0.0.1:3000/ で「モック API の応答 正常」と表示され、「確認範囲を見る」で説明が開く。本番ビルドの確認は開発サーバーを停止し、以下を実行する。

```sh
npm ls --all
npm run lint
npm run typecheck
npm test
npm run build
npm start
```

## サーバーと画面の境界

- App Router の Server Component が固定の GET を組み立てるサーバー専用モジュールを呼ぶ。開発用の応答はプロセス内で生成し、外部通信は行わない。現状のページはビルド時に静的生成される。実 API の稼働監視には使わない。
- Client Component には真偽値だけを渡し、説明の開閉を担当させる。任意 URL の中継、ブラウザからの Spring 呼び出し、DB アクセス、業務計算は行わない。
- [構成書](../../docs/ARCHITECTURE.md) と [参考実装](https://github.com/netakiryosuke/nextjs-ddd-sample) に従い、認証や業務画面の導入時に必要なアプリケーション処理を追加する。

## 依存更新

[Node.js LTS](https://nodejs.org/en/about/previous-releases) と [Next.js のサポート期間](https://nextjs.org/support-policy) を確認し、固定版・ロックファイルを更新して `npm audit` と上記の検証を行う。Next.js が開発時に独自の AGENTS.md を生成しないよう、エージェント向け規則の生成とアップグレード通知を無効にしている。

ESLint 10 に未対応の peer 依存を避けるため、[Next.js 公式プラグイン](https://nextjs.org/docs/app/api-reference/config/eslint) を直接使用する。React Hooks と TypeScript の推奨設定を組み合わせ、peer 依存の厳密チェックを有効にする。

## 認証セッションストア（#30）

認証ストア単独の開発・結合試験には PostgreSQL 17.12 の新規ローカル専用インスタンスを用意する。既存の業務 DB や Keycloak DB に初期化スクリプトを実行してはならない。管理者ロールは初期化のみ使用し、アプリは専用論理 DB `storefront_auth` の非所有者ロール `storefront_auth_app` で接続する。物理配置は接続設定から独立しており、本番のロール・マイグレーション管理は別途設計する。

```sh
# PGHOST/PGPORT/PGUSER/PGPASSWORD はローカルの新規インスタンス管理者へ設定
# 使い捨てローカル試験専用パスワード（本番では使用しない）
app_password="$(openssl rand -hex 24)"
psql -X -d postgres -v "app_password=$app_password" -f db/init-local.sql
STOREFRONT_AUTH_TEST_DATABASE_URL="postgres://storefront_auth_app:$app_password@$PGHOST:$PGPORT/storefront_auth" \
STOREFRONT_AUTH_TEST_ADMIN_DATABASE_URL="postgres://$PGUSER:$PGPASSWORD@$PGHOST:$PGPORT/storefront_auth" npm run test:postgres
```

初期化は新規 DB に対して一度だけ実施する。通常の `npm test` とは別に明示的に起動する結合試験であり、接続情報がない場合は失敗させる。実 DB ジョブの CI 追加は別変更で扱う。

## 顧客 OIDC ログイン（WIP）

顧客 Realm は `customer`、confidential client は `storefront`、アクセス token の受入 audience は `member-api`。ローカル試験用 Realm 定義は `auth/local/customer-realm.json`。本番構成では使わない。実行には `AUTH_URL`、`AUTH_SECRET`（認証 Cookie 専用）、`STOREFRONT_KEYCLOAK_ISSUER`、`STOREFRONT_KEYCLOAK_CLIENT_SECRET`、`STOREFRONT_AUTH_DATABASE_URL`、`STOREFRONT_AUTH_TOKEN_KEY`（別の32バイト無作為鍵、base64url）を安全な環境変数で設定する。実秘密はコミットしない。ブラウザのログイン入口は `/api/auth/signin`。保護業務 API には接続しない。

### ローカルメール・ブラウザ結合試験

`auth/local/test-oidc.py` は外部メール配送を行わず、loopback の 1025 番ポートで使い捨ての SMTP 受信器を立ち上げる。顧客 Realm のインポート定義もこの接続先を使用する。

1. PostgreSQL 17.12 の新規ローカル専用 DB を上記の SQL で初期化する。
2. [Keycloak 26.8.4](https://github.com/keycloak/keycloak/releases/tag/26.8.4) の新規ローカル環境の `data/import` に `auth/local/customer-realm.json` を置く。テスト専用のランダム管理者パスワードを `KC_BOOTSTRAP_ADMIN_PASSWORD`、ユーザー名を `KC_BOOTSTRAP_ADMIN_USERNAME` に設定し、`bin/kc.sh start-dev --import-realm --http-host 127.0.0.1 --http-port 8080` で起動する。
3. Keycloak の生成した storefront client secret を取得し、上記の環境変数を設定する。issuer は `http://127.0.0.1:8080/realms/customer`、AUTH_URL は `https://localhost:3443` とする。Cookie 鍵と DB 暗号鍵は別々に生成する。
4. Node 26.15.1 で `npm ci && npm run build && npm start`。別のターミナルで同じ使い捨ての管理者・BFF 環境変数を設定し、Python の Playwright と Chromium を用意する。 localhost と 127.0.0.1 をブラウザで混在させると CSRF Cookie が送信されない。次のローカル専用 HTTPS 入口を別プロセスで起動し、BCL は Realm 定義どおり loopback の 3000 番へ直接送る。

   ```sh
   tls=$(mktemp -d)
   openssl req -x509 -newkey rsa:2048 -nodes -keyout "$tls/key" -out "$tls/cert" -subj /CN=localhost -addext subjectAltName=DNS:localhost -days 1
   node auth/local/https.mjs "$tls/key" "$tls/cert"
   ```

5. `CHROMIUM_PATH=/path/to/chromium python3 auth/local/test-oidc.py` を実行する。テストは合成のメールアドレス・ユーザーのみ使用する。Cookie に記録される JWE を復号し、DB 行とブラウザ取得データを比較する子プロセスを実行する。トークン自体は表示しない。

自己署名証明書の許容はこのローカル試験用ブラウザに限る。試験ユーザーの DB 行だけを更新期限直前にして実 refresh と世代更新を確認する。既定は Keycloak 管理 API による強制ログアウトと BCL、同じコマンドに `TEST_LOGOUT=local` を設定すると BFF の POST と SSO 終了を試す。いずれも旧 Cookie を再提示して拒否を確認する。使い捨て環境だけで実施し、終了後は環境と一時鍵を破棄する。

### Back-channel logout（WIP）

`POST /api/auth/backchannel-logout` は固定顧客 issuer の RS256 署名付き logout token のみを受付け、audience・iat/exp/jti・events・nonce不在・sid/subを検証する。フォームの最大長は16KiB。専用DBにイベント記録と失効を同一トランザクションで保存する。再送は同一jti・同一イベントの場合のみ冪等成功。DB/JWKS取得障害は503、無効な入力は400、成功は200。PII・生token・SQLパラメータはエラー応答やログへ出さない。

発行元単位の短いトランザクションロックでログイン作成と失効を直列化し、遅れて到着した同じsidのログインやsubのみのイベント以前に発行されたログインを拒否する。sub-onlyイベントは現存する該当主体のセッション全体を失効する。ログアウトによる失効は既存refreshの世代比較でも保護する。配送保証は仮定しない。

### Server-side refresh・通常ログアウト（WIP）

残り30秒以内の access token は返さず、DBの更新権を取得した1要求だけが固定Keycloak token endpointへrefresh tokenを一度送信する。後続要求は新世代の保存を待ち、期限切れclaim、応答喪失、拒否、不正署名/issuer/aud/client/sub/sid/scope・refresh token再利用では再認証させる。業務POSTの再送は行わない。保存された以前の署名検証済みaccess tokenはscope比較にのみ利用し、refreshで権限拡大を許さない。member API 個別の用途別scope・IdP現行セッション検証は後続であり、保護業務APIには接続していない。

同一originからの `POST /api/auth/signout` はJWE参照を検証し、専用DBの失効コミット成功後だけCookieを削除して固定Keycloak logout endpointへ303で誘導する。DB障害時は503としCookieを保持する。外部redirectやAuthorization Bearerからの参照入力は受け付けない。

### 共有ストア障害からの復旧（認証専用オペレーター）

DB の `auth_session_gate` に受付可否・世代・PostgreSQL起動時刻を保存する。BFF の全セッションSQLは共通の共有トランザクションロック下でゲートを読み、受付停止・前回承認されたDB起動時刻と異なる場合を拒否する。アプリDBロールはゲートをSELECTできるだけで、受付を変更できない。DBエラーを観測したプロセスでは同じ世代での再開を拒否する。エラー発生前に世代を把握していなかったプロセスは、管理復旧が確認できるまで再起動しない。DBの起動時刻を利用するため単なるネットワーク断の全インスタンス自動検出は不可能であり、外部の障害監視・通信遮断・復旧責任者は別途必要。

**運用手順（DB復旧時に実施、アプリの通常機能ではない）**

1. 障害検知の時点で独立した運用者がすべてのBFFへの認証・保護操作の受付を外部入口で遮断し、可能な限り処理中要求を停止する。DBに到達できない間は失効要求の成功を返さない。通信断を観測できなかったBFFや再起動したBFFだけで障害を判定しない。
2. DB が復旧しても外部入口を閉じたまま、専用DBメンテナンス所有者として `psql -X -v ON_ERROR_STOP=1 -d storefront_auth -f db/operations/close.sql` を実行する。これは排他ロック下で受付を停止する。DBに直接到達できなければ次に進まない。
3. 同じ専用DB所有者で `psql -X -v ON_ERROR_STOP=1 -d storefront_auth -f db/operations/recover.sql` を実行する。停止を確認し、全旧セッションの永続失効・進行中refresh取消・世代更新・現在のDB起動時刻の記録・受付再開を同じトランザクションにまとめる。中断時は全体がロールバックされる。旧Cookieの世代は復活しない。
4. 障害を観測したBFFのローカルラッチが新世代を確認していることを確認する（起動前にDB障害を観測し旧世代を把握できなかったものは、この操作完了後に管理者が再起動する）。各BFFから旧参照拒否と新ログインを確認した後、外部入口を再開する。
5. DBバックアップ復元でも同じ手順で全旧セッションを無効化する。IdP側セッション現行性の確認、BCL配送に依存しない保護業務APIの認可、監視・環境配備、暗号鍵ローテーション、失効記録保持期限の確定/削除処理は未完了。DB/外部境界の両方を経た試験が必要であり、現WIPを本番へ公開しない。

実 DB 結合試験は使い捨てDBに限り、上記 `STOREFRONT_AUTH_TEST_ADMIN_DATABASE_URL` の管理者接続で受付の停止・復旧を実行する。業務 DB、共有された実DBでは実行しない。

### 手動結合確認の補足

- Keycloak の既定設定で sid と sub、ローカルの backchannel.logout.session.required を一時的に false にして sub のみの失効イベントを確認する。両方欠落は署名付き fixture で試す。署名鍵の優先順位を変更し、BFF を再起動せず新しい鍵でログインできることも確認する。
- 2 本目の production BFF を同じ認証設定で別ポートに起動する。テスト用 Cookie で更新期限直前の同一セッションを両方から並行して読み、世代が一つだけ進むことを確認する。専用 DB 停止時と再起動直後には両方の session 応答に有効期限が返らず、停止中の signout は 503。上記の復旧後も旧 Cookie が無効で新規ログインできることを確認する。
- 保護操作の受信側は署名・issuer・audience・azp・期限・用途別 scope を検証し、API 専用 confidential client から固定の Keycloak introspection endpoint に対象 access token を照会する。BFF に API secret を置かない。active=true が確認できない場合は拒否。ローカルの member-api client で同一 token が強制ログアウト前後に true → false と変化した。保護要求ごとに 1 往復追加される。タイムアウト 2 秒を検証用の上限とし、負荷試験と会員状態照会は #31 で行う。

### 鍵と記録の運用境界

絶対期限は 8 時間、無操作期限は 30 分、更新権の期限は 15 秒。現行の起動設定は暗号鍵 v1 のみを読む。鍵交換時は全入口を閉じ、全 BFF を停止し、上記の復旧処理で全旧参照を失効させる。全 BFF の Cookie 鍵と DB 暗号鍵をそれぞれ別の新しい乱数に更新してから再起動し、旧 Cookie 拒否と新規ログインを確認する。旧鍵への巻き戻しや旧セッションの復元はしない。無停止交換は対象外。

失効記録の削除は BFF に許可しない。対象セッションの絶対期限、関連する更新権の期限、遅延した認証応答や BCL の受理可能期間をすべて過ぎるまで保持する。保持上限、削除ジョブ、バックアップの廃棄方針と監視責任者は実運用前に決める。ローカルでは試験終了後、使い捨て DB を環境単位で破棄する。

### 復旧前の認証情報を持ち越さないための契約

- 既存の 003 適用済み DB は外部入口を閉じ、旧 BFF を停止して所有者が `db/migrations/004_authentication_boundary.sql` を一度適用する。受付は停止したまま上記の復旧手順へ進む。旧版との混在運用は禁止。
- 復旧時に DB 時刻の秒単位の整数部に 5 秒を加えた値を受付下限として世代と同時に保存する。過去の下限は下げない。IdP と DB の時計差が 5 秒以内と確認できなければ再開しない。復旧中は IdP 側の進行中の認可も終了させ、BFF の旧 state・PKCE Cookie を無効化してから新しい認証フローを開始する。
- `create` の authenticatedAt と issuedAt は、署名・発行元・宛先・nonce 等を検証した ID token の auth_time と iat（Unix 秒）からそれぞれ取得する。欠落時は拒否する。リクエストの自己申告値、受信時刻、更新時の iat で認証時刻を代用しない。復旧下限と同じ秒も拒否するため、IdP の時計が下限を超えてから再認証する。
- 作成処理は共有ロック下で受付下限を検査し、同じ SQL で世代を取得して保存する。先に保存済みなら復旧で無効化され、復旧を待った旧認証なら保存できない。BCL が届かない場合の保護操作には別途 IdP への現行性照会が必要。
