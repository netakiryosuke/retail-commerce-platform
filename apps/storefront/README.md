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

### 共有ストア障害からの復旧（認証専用オペレーター）

DB の `auth_session_gates` に受付可否・世代・PostgreSQL起動時刻を保存する。BFF の全セッションSQLは共通の共有トランザクションロック下でゲートを読み、受付停止・前回承認されたDB起動時刻と異なる場合を拒否する。アプリDBロールはゲートをSELECTできるだけで、受付を変更できない。DBエラーを観測したプロセスでは同じ世代での再開を拒否する。エラー発生前に世代を把握していなかったプロセスは、管理復旧が確認できるまで再起動しない。DBの起動時刻を利用するため単なるネットワーク断の全インスタンス自動検出は不可能であり、外部の障害監視・通信遮断・復旧責任者は別途必要。

**運用手順（DB復旧時に実施、アプリの通常機能ではない）**

1. 障害検知の時点で独立した運用者がすべてのBFFへの認証・保護操作の受付を外部入口で遮断し、可能な限り処理中要求を停止する。DBに到達できない間は失効要求の成功を返さない。通信断を観測できなかったBFFや再起動したBFFだけで障害を判定しない。
2. DB が復旧しても外部入口を閉じたまま、専用DBメンテナンス所有者として `psql -X -v ON_ERROR_STOP=1 -d storefront_auth -f db/operations/close.sql` を実行する。これは排他ロック下で受付を停止する。DBに直接到達できなければ次に進まない。
3. 同じ専用DB所有者で `psql -X -v ON_ERROR_STOP=1 -d storefront_auth -f db/operations/recover.sql` を実行する。停止を確認し、全旧セッションの永続失効・進行中refresh取消・世代更新・現在のDB起動時刻の記録・受付再開を同じトランザクションにまとめる。中断時は全体がロールバックされる。旧Cookieの世代は復活しない。
4. 障害を観測したBFFのローカルラッチが新世代を確認していることを確認する（起動前にDB障害を観測し旧世代を把握できなかったものは、この操作完了後に管理者が再起動する）。各BFFから旧参照拒否と新ログインを確認した後、外部入口を再開する。
5. バックアップ復元でも同じ手順で全旧セッションを無効化する。認証入口との結合は後続変更で扱う。

実 DB 結合試験は使い捨てDBに限り、上記 `STOREFRONT_AUTH_TEST_ADMIN_DATABASE_URL` の管理者接続で受付の停止・復旧を実行する。業務 DB、共有された実DBでは実行しない。

### 復旧前の認証情報を持ち越さないための契約

- 既存003適用済みDBは、外部入口を閉じ旧BFFを停止して所有者が004を一度適用する。既存004適用済みDBでは、**旧リリースの** `db/operations/close.sql`（旧表名）を先に実行して受付を閉じる。外部入口を遮断したまま、所有者が `psql -X -v ON_ERROR_STOP=1 -d storefront_auth -f db/migrations/005_session_hash_constraints.sql` を一度適用する。失敗時は旧表・旧値と受付停止を保持し、勝手に再開しない。成功後に新リリースのrecoverを実行し、旧BFF混在なし、新BFF起動・旧Cookie拒否・新認証確認後に外部入口を再開する。
- 復旧時に DB 時刻の秒単位の整数部に 5 秒を加えた値を受付下限として世代と同時に保存する。過去の下限は下げない。IdP と DB の時計差が 5 秒以内と確認できなければ再開しない。復旧中は IdP 側の進行中の認可も終了させ、BFF の旧 state・PKCE Cookie を無効化してから新しい認証フローを開始する。
- `create` の authenticatedAt と issuedAt は、署名・発行元・宛先・nonce 等を検証した ID token の auth_time と iat（Unix 秒）からそれぞれ取得する。欠落時は拒否する。リクエストの自己申告値、受信時刻、更新時の iat で認証時刻を代用しない。復旧下限と同じ秒も拒否するため、IdP の時計が下限を超えてから再認証する。
- 作成処理は共有ロック下で受付下限を検査し、同じ SQL で世代を取得して保存する。先に保存済みなら復旧で無効化され、復旧を待った旧認証なら保存できない。BCL が届かない場合の保護操作には別途 IdP への現行性照会が必要。

### 顧客のバックチャネルログアウト

Keycloak の顧客 Realm で `storefront` の Backchannel Logout URL を BFF の HTTPS `/api/auth/backchannel-logout` に設定する。Keycloak が接続先を信頼できるように CA を設定し、証明書検証を有効にする。Node.js の POST ルートは初回の呼び出し時に次のサーバー専用設定を読み込む。

- `STOREFRONT_KEYCLOAK_ISSUER` は顧客 Realm の固定 issuer。BFF はこの配下の JWKS を取得する。
- `STOREFRONT_AUTH_DATABASE_URL` は上記の専用アプリロールで接続する PostgreSQL URL。
- `STOREFRONT_AUTH_TOKEN_KEY` は既存のセッション保管鍵 v1（32バイト、パディングなし base64url）。ログイン用のクライアントシークレットや Cookie 鍵はこのルートには不要。

失効記録後の応答は空の 200。不正入力は 400、設定・鍵取得・DB の障害は 503 を返す。Keycloak の管理操作成功だけでは配送を確認できない。再送を前提にせず、保護操作では別途 API 側で IdP のセッション現行性を確認する。失効記録の欠落が疑われる場合は上記の復旧手順を守る。稼働中の BFF と試験用 DB を共有しない。

`npm test` で未設定時の拒否を、上記の `npm run test:postgres` でローカル JWKS と署名済み通知を使った POST から実 DB までの失効を検証する。通常ログイン・サインアウト・Cookie 発行はこのルートの対象外。

### 顧客ログインとログアウト

BCLの設定に加え、サーバーに AUTH_URL（末尾スラッシュなしの固定HTTPS origin）、AUTH_SECRET（独立した32バイト以上の乱数をbase64url化）、STOREFRONT_KEYCLOAK_CLIENT_SECRET を設定する。顧客Realmでメール確認を必須とし、storefront に同一originの /api/auth/callback/keycloak とログアウト後の / を登録する。入口でHost・転送ヘッダーを固定し、認証URLのクエリやCookieをログに残さない。

- /api/auth/signin からログインする。認可パラメータの上書きを防ぐため、Keycloakへのログイン開始は同一originのクエリなしPOSTに限定する。
- GET /api/auth/session は有効時に期限だけを返す。Cookieの暗号化参照だけでは認可しない。保護業務APIでのIdP現行性・会員資格の確認は後続。
- 同一originから POST /api/auth/signout するとDB失効後にCookieを消し、303でKeycloakへ進む。SSO終了は別途完了が必要。DB障害時は503でCookieを保持し、上記の復旧手順に従う。
