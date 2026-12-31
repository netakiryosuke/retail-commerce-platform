# 会員管理 Web

[会員設計の G](../../docs/MEMBER_LIFECYCLE.md) に対応する独立した Next.js アプリです。顧客向け Web や EC 管理画面と分け、ローカルでは 127.0.0.1:3002 を使います。

## 単独起動

Node.js は `.node-version` の版を使います。以下は `apps/member-admin` で実行します。初回の依存取得後は他サービスや環境変数なしで動作します。

```sh
npm ci
npm run dev
```

http://127.0.0.1:3002/ を開き、「会員管理」とモック応答「正常」が表示され、「確認範囲を見る」で説明を開閉できることを確認します。開発サーバーを停止し、次の検査後に `npm start` でも同じ操作を確認できます。

## Web CI と同じ検査

```sh
npm ls --all > /dev/null
npm run lint
npm run typecheck
npm test
npm run build
```

Server Component が BFF として `server-only` の固定モックを読み、Client Component へ真偽値だけを渡します。本番ビルドでは静的に生成され、実サービスの死活監視には使えません。DB 接続、任意のパスへのプロキシ、公開 API はありません。スタッフ認証は #37、会員照会は #38 で扱います。

## #37 スタッフ認証境界（第一段階）

この段階ではstaff Realm専用の署名検証、MFA claim・役割検証、Cookie/リダイレクト境界だけを実装する。Auth.js・セッションDBへは未配線であり、ログイン・ログアウト・Back-channel logoutのHTTPルートは公開していない。従来の動作確認ページは保護済み会員画面ではない。

ローカルKeycloakの検証構成は次の契約に一致させる。顧客RealmやEC管理clientを流用しない。

- Realm名 `staff`、会員管理BFF client ID `member-admin`（confidential、Standard Flowのみ）。PKCE S256、登録済みの正確なcallback URIとpost-logout戻り先のみ。Direct Access Grants、Implicit Flow、Service Accountsは無効。
- リソース側のclient ID / access token audience は `member-admin-api`。client roles `search`、`status`、`detail`、`delegated-withdraw` を分離し、必要な役割だけをスタッフに付与する。OIDC access tokenにこのclientのrolesを `resource_access.member-admin-api.roles` として発行し、他API audienceを混在させない。ID token audienceは `member-admin` のみ。
- ローカルMFA検証はパスワードとOTPを必須とする専用Browser Flowを設定し、ACR `2` をLoA 2へ対応付ける。ACRのdefault/minimum、接続clientのBrowser Flowを設定しても、付与されたtokenの検証は省略しない。パスワード認証のAuthenticator Referenceを `pwd`、OTP認証を `otp` にし、実行したAuthenticator ReferenceからID・access tokenの `amr` を発行する。実認証を示す `acr` と `auth_time` を両tokenで発行する。固定文字列mapperでMFA成功を装わない。実Keycloakでこのprofileを確認できるまでは接続しない。
- 専用issuerは `https://<private-identity-host>/realms/staff` （ローカルのみループバックHTTP可）。OIDC署名鍵は固定issuerの公開JWKSから検証する。未検証tokenから接続先を決めない。
- BFFは顧客/EC管理と異なるホスト・Cookie名・Auth.js暗号鍵・専用セッション論理DB/ロール・トークン暗号鍵を使用する。ローカルも顧客アプリと別ホスト名を使う（例：顧客 `127.0.0.1`、会員管理 `localhost`）。本番Cookieは `__Host-member-admin` 接頭辞、Secure・HttpOnly・SameSite=Lax、Path=/・Domainなし。ローカルHTTPだけ非Secureの独自名。Cookieにはランダムな参照以外のtokenを入れない。
- SSO終了URLは専用clientと登録済み戻り先だけとし、アプリの永続失効とCookie削除より前には誘導しない。Back-channel logoutの検証後は専用ストアに失効・再送記録を永続化してから成功応答する。

実IdP設定・専用Auth.js/暗号化セッションストアの配線、期限・refresh・並行失効・復旧ゲート、SSO終了とBack-channel logout配信、保護APIへの現行性確認とMethod Security、実ブラウザ結合試験は後続の必須作業。JWTの署名済み権限だけで実会員データにアクセスさせない。現段階のunit testは署名fixtureでMFA/issuer/audience/client/roles・Cookie設定を検証する。

## 会員管理BFF専用認証DB（#37）

顧客・EC管理・会員・KeycloakのDB/ロール/鍵は再利用しない。#115の既存001〜004の契約を専用論理DB `member_admin_auth` に適用する。アプリロールは非所有の `member_admin_auth_app`、所有者は別ロール。現在はサーバー内部のストアとPostgreSQLアダプターまでであり、Auth.js・公開ログイン・BCL HTTP入口は未配線。

使い捨てのPostgreSQL 17.12検証インスタンスだけを新規に起動し、所有者 `member_admin_auth_owner` で `postgres` DBに接続して `db/init-local.sql` を適用する。インスタンスは専用privateデータディレクトリ・未使用ポート・127.0.0.1へのみlistenし、所有者パスワード、アプリパスワード、64桁小文字hexの検証マーカーはその都度ランダム生成して環境変数で渡す。パスワードをCLI引数・ログ・Gitへ記載しない。初期化と実DBテストは専用fixture以外に実行しない。

- `MEMBER_ADMIN_AUTH_TEST_APP_PASSWORD` / `MEMBER_ADMIN_AUTH_TEST_MARKER` は初期化用の使い捨て値。
- `MEMBER_ADMIN_AUTH_TEST_ISOLATED=true`、同じ数値loopbackホスト・明示ポート・専用DBの `MEMBER_ADMIN_AUTH_TEST_DATABASE_URL` と `MEMBER_ADMIN_AUTH_TEST_ADMIN_DATABASE_URL`、同じマーカーを設定して `npm run test:postgres` を実行。アプリ/所有者の接続をいずれもDB内マーカーと照合してからテストする。
- `npm test` はDBへ接続しないunit test。実DBでは独立poolのrefresh/失効競合、受付停止・DB障害観測、復旧後の旧参照/古い認証時刻の拒否、DB起動時刻不一致を確認する。

復旧時は顧客BFFと同じく外部入口を遮断してから専用DB所有者が `db/operations/close.sql` / `recover.sql` を実行する。障害前世代を観測しなかったBFFは復旧後に再起動し、旧セッションを復元しない。受付再開には旧参照拒否・新認証の確認が必要。これは実運用の自動復旧や認証入口の公開を意味しない。
