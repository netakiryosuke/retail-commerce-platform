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

## 認証セッションストア（#30、BFF 接続前）

認証ストア単独の開発・結合試験には PostgreSQL 17.12 の新規ローカル専用インスタンスを用意する。既存の業務 DB や Keycloak DB に初期化スクリプトを実行してはならない。管理者ロールは初期化のみ使用し、アプリは専用論理 DB `storefront_auth` の非所有者ロール `storefront_auth_app` で接続する。物理配置は接続設定から独立しており、本番のロール・マイグレーション管理は別途設計する。

```sh
# PGHOST/PGPORT/PGUSER/PGPASSWORD はローカルの新規インスタンス管理者へ設定
# 使い捨てローカル試験専用パスワード（本番では使用しない）
app_password="$(openssl rand -hex 24)"
psql -X -d postgres -v "app_password=$app_password" -f db/init-local.sql
STOREFRONT_AUTH_TEST_DATABASE_URL="postgres://storefront_auth_app:$app_password@$PGHOST:$PGPORT/storefront_auth" npm run test:postgres
```

初期化は新規 DB に対して一度だけ実施する。通常の `npm test` とは別に明示的に起動する結合試験であり、接続情報がない場合は失敗させる。CI では使い捨ての実 PostgreSQL で実行する。認証フローや DB 障害後の全旧セッション無効化は未接続・未完成。

## 顧客 OIDC ログイン（WIP）

顧客 Realm は `customer`、confidential client は `storefront`、アクセス token の受入 audience は `member-api`。ローカル試験用 Realm 定義は `auth/local/customer-realm.json`。本番構成では使わない。実行には `AUTH_URL`、`AUTH_SECRET`（認証 Cookie 専用）、`STOREFRONT_KEYCLOAK_ISSUER`、`STOREFRONT_KEYCLOAK_CLIENT_SECRET`、`STOREFRONT_AUTH_DATABASE_URL`、`STOREFRONT_AUTH_TOKEN_KEY`（別の32バイト無作為鍵、base64url）を安全な環境変数で設定する。実秘密はコミットしない。ブラウザのログイン入口は `/api/auth/signin`。DB 失効と SSO logout、refresh、復旧時全無効化、メール受信試験は未実装で、保護業務APIには接続しない。`npm ci`、lint、typecheck、test、build、production audit は検証済み。実 Keycloak と実 DB を同時起動したブラウザ経由の OIDC 結合試験は未確認。

### ローカルメール・ブラウザ結合試験（未完了）

`auth/local/test-oidc.py` は外部メール配送を行わず、loopback の 1025 番ポートで使い捨ての SMTP 受信器を立ち上げる。顧客 Realm のインポート定義もこの接続先を使用する。

1. PostgreSQL 17.12 の新規ローカル専用 DB を上記の SQL で初期化する。
2. [Keycloak 26.8.4](https://github.com/keycloak/keycloak/releases/tag/26.8.4) の新規ローカル環境の `data/import` に `auth/local/customer-realm.json` を置く。テスト専用のランダム管理者パスワードを `KC_BOOTSTRAP_ADMIN_PASSWORD`、ユーザー名を `KC_BOOTSTRAP_ADMIN_USERNAME` に設定し、`bin/kc.sh start-dev --import-realm --http-host 127.0.0.1 --http-port 8080` で起動する。
3. Keycloak の生成した storefront client secret を取得し、上記の環境変数を設定する。issuer は `http://127.0.0.1:8080/realms/customer`、AUTH_URL は `http://127.0.0.1:3000` とする。Cookie 鍵と DB 暗号鍵は別々に生成する。
4. Node 26.15.1 で `npm ci && npm run build && npm start`。別のターミナルで同じ使い捨ての管理者・BFF 環境変数を設定し、Python の Playwright と Chromium を用意する。
5. `CHROMIUM_PATH=/path/to/chromium python3 auth/local/test-oidc.py` を実行する。テストは合成のメールアドレス・ユーザーのみ使用する。Cookie に記録される JWE を復号し、DB 行とブラウザ取得データを比較する子プロセスを実行する。トークン自体は表示しない。

Keycloak、実 PostgreSQL、BFF 同時起動とテスト用未確認ユーザーの作成は確認済み。実ブラウザのシステム実行ファイルが欠落し、公式 Playwright ダウンロードが 403 となった。別の一時 Chromium で再試行する段階で開発環境が消失したため、メール送信/確認、ログイン、JWE 内容、Client bundle 非露出、HTTPS Cookie は未確認。テストは未完成であり #30 の受入成功とは扱わない。

### Back-channel logout（WIP）

`POST /api/auth/backchannel-logout` は固定顧客 issuer の RS256 署名付き logout token のみを受付け、audience・iat/exp/jti・events・nonce不在・sid/subを検証する。フォームの最大長は16KiB。専用DBにイベント記録と失効を同一トランザクションで保存する。再送は同一jti・同一イベントの場合のみ冪等成功。DB/JWKS取得障害は503、無効な入力は400、成功は200。PII・生token・SQLパラメータはエラー応答やログへ出さない。

発行元単位の短いトランザクションロックでログイン作成と失効を直列化し、遅れて到着した同じsidのログインやsubのみのイベント以前に発行されたログインを拒否する。sub-onlyイベントは現存する該当主体のセッション全体を失効する。ログアウトによる失効は既存refreshの世代比較でも保護する。DB停止中に受領した失効が配送されない場合の全旧セッション無効化、IdP現行セッション検証、記録の保持期限、実KeycloakのBCL動作と性能測定は別途必要。現時点で保護された業務APIに接続しない。

### Server-side refresh・通常ログアウト（WIP）

残り30秒以内の access token は返さず、DBの更新権を取得した1要求だけが固定Keycloak token endpointへrefresh tokenを一度送信する。後続要求は新世代の保存を待ち、期限切れclaim、応答喪失、拒否、不正署名/issuer/aud/client/sub/sid/scope・refresh token再利用では再認証させる。業務POSTの再送は行わない。保存された以前の署名検証済みaccess tokenはscope比較にのみ利用し、refreshで権限拡大を許さない。member API 個別の用途別scope・IdP現行セッション検証は後続であり、保護業務APIには接続していない。

同一originからの `POST /api/auth/signout` はJWE参照を検証し、専用DBの失効コミット成功後だけCookieを削除して固定Keycloak logout endpointへ303で誘導する。DB障害時は503としCookieを保持する。外部redirectやAuthorization Bearerからの参照入力は受け付けない。IdPのSSO終了・失敗時表示の実ブラウザ確認、DB復旧での全旧セッション無効化、暗号鍵版/記録保持期限は未完了。
