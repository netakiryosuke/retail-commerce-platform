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
