# 開発用 App の明示起動（#3 前半）

## 初回導入

1. PM が #4 の基準で別担当による設計・コードレビューを手配し、修正後の SHA を記録する。
2. PM・PO が初回のみ本人名義での作成と承認方法に合意したら、GitHub の Compare で main ← chore/github-app-workflow の SHA を再確認し、本人が「Enable manually reviewed pull requests through GitHub App」で PR を作る。本文はテンプレートに沿い、日本語で検証・独立レビュー・例外合意を記録し、Refs #3 とする。作成者本人は自己承認できないため、必要なら PO の明示承認を Issue に残す。CI 未整備などの未充足条件は PM・PO に相談し、合格扱いしない。条件確認後に PM が Squash merge する。既定ブランチへの導入前は dispatch できない。
3. 次の鍵管理を完了してから、権限のある担当（起動できなければ PM）が Actions → GitHub App → Run workflow で main と smoke を選ぶ。実行者・ref・結果を記録する。UI は write 権限、API は Actions write が必要。読み取り成功だけでは起動権限を証明できない。

## 鍵管理と残余リスク

[PO の承認](https://github.com/netakiryosuke/retail-commerce-platform/issues/3#issuecomment-8121221610)に基づき、GitHub Free の非公開リポジトリで repository secret `APP_PRIVATE_KEY` と variable `APP_CLIENT_ID` を使う。書き込み権限を持つ人・連携アプリ・エージェントをすべて信頼できることが前提。権限追加時はこの前提を再確認する。

- dispatch は任意 ref を指定できる。正規ジョブは対象の非公開リポジトリ（ID 1513492699）の main で初回のみ実行し、起動時の固定 SHA から検証コードだけ取得する。作業ブランチのコードは実行しない。
- 鍵は main に隔離されない。別 ref の改変版や別 workflow はこの条件を外して鍵を利用でき、App のインストール範囲・付与権限までアクセスが広がり得る。全ブランチで workflow 変更を精査し、信頼が崩れたら利用を停止して鍵を失効する。終了時の鍵失効と Secret 削除は [#7](https://github.com/netakiryosuke/retail-commerce-platform/issues/7) で管理する。
- App のインストールは当該リポジトリだけに維持する。[公式 action](https://github.com/actions/create-github-app-token/tree/v3.5.0) は owner と repositories を双方省略して現在のリポジトリに限定し、ジョブ終了時にトークンを失効する。smoke は Metadata read でアクセス可能なリポジトリが当該非公開リポジトリ 1 件だけか確認する。これは発行トークンの検査であり、App 自体のインストール設定は別途確認する。PR は Contents read と Pull requests write（Metadata read は付随）。App に Actions write は不要。

## 通常の PR

独立レビュー済み SHA と最新 HEAD を確認し、作成中は push を止める。下記形式の request.json を手元で用意し、本文はテンプレートに沿って埋める。入力は公開可能な内容に限る。

```json
{
  "operation": "open-pr",
  "head": "docs/example",
  "base": "main",
  "title": "Clarify the setup instructions",
  "body": "Motivation\n----------\n…\n\nProposed changes\n----------------\n…\n\nAppendix\n--------\n…",
  "reviewed_sha": "<独立レビュー済みの40桁の小文字16進SHA>"
}
```

明示的に対象リポジトリで `gh workflow run github-app.yml --ref main --json < request.json` を実行する。head は同一リポジトリの英数字・下線・ハイフン・ドット・スラッシュからなる作業ブランチに限定する。

SHA 入力はレビューの証明にならない。PM は記録を照合する。[PR 作成 API](https://docs.github.com/en/rest/pulls/pulls#create-a-pull-request) は HEAD を原子的に固定できない。直前の ref と作成応答を検査するが、失敗時にも PR が存在し得る。再実行前に PR を確認し、不一致ならマージを止めて Draft 化または閉じ、再検証・再レビューする。自動再試行はしない。

最初の小さな App PR で作成者、最新 SHA、CI、Codex の結果、イベント受信、PO の正式レビュー可否を確認する。レビュー完了と APPROVED は別に記録する。Issue・通常コメント・インライン返信は別変更で操作ごとに入力と権限を限定する。

ローカル検証は `node --test .github/app.test.mjs` と `actionlint .github/workflows/github-app.yml` で行う。
