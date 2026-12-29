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

顧客 Realm は `customer`、confidential client は `storefront`、アクセス token の受入 audience は `member-api`。ローカル試験用 Realm 定義は `auth/local/customer-realm.json`。本番構成では使わない。実行には `AUTH_URL`、`AUTH_SECRET`（認証 Cookie 専用）、`STOREFRONT_KEYCLOAK_ISSUER`、`STOREFRONT_KEYCLOAK_CLIENT_SECRET`、`STOREFRONT_AUTH_DATABASE_URL`、`STOREFRONT_AUTH_TOKEN_KEY`（別の32バイト無作為鍵、base64url）を安全な環境変数で設定する。実秘密はコミットしない。ブラウザのログイン入口は `/api/auth/signin`。DB 失効と SSO logout、refresh、復旧時全無効化、メール受信試験は未実装で、保護業務APIには接続しない。現在のWIPは環境切断により lockfile 再生成・追加試験が未完了。復旧したら `npm install --package-lock-only`、`npm ci`、lint/typecheck/test/build/audit を再実行する。
