# 基幹売上管理 Web

[基幹売上・イベント連携設計 §5](../../docs/CORE_SALES_EVENTS.md) に対応する独立した Next.js アプリです。顧客向け Web や他の管理画面と分け、ローカルでは 127.0.0.1:3003 を使います。

## 単独起動

Node.js は `.node-version` の版を使います。以下は `apps/core-admin` で実行します。初回の依存取得後は他サービスや環境変数なしで動作します。

```sh
npm ci
npm run dev
```

http://127.0.0.1:3003/ を開き、「基幹売上管理」とモック応答「正常」が表示され、「確認範囲を見る」で説明を開閉できることを確認します。開発サーバーを停止し、次の検査後に `npm start` でも同じ操作を確認できます。

## Web CI と同じ検査

```sh
npm ls --all > /dev/null
npm run lint
npm run typecheck
npm test
npm run build
```

Server Component が BFF として `server-only` の固定モックを読み、Client Component へ真偽値だけを渡します。本番ビルドでは静的に生成され、実サービスの死活監視には使えません。DB・Kafka 接続、任意のパスへのプロキシ、公開 API はありません。未認証の開発確認画面であり、業務データを扱う前にスタッフ認証（#109）を導入します。基幹レポート画面（#112）や実 API 連携は後続です。

共通 Web CI への対象追加は別差分とし、上記コマンドを全て実行する必要があります。
