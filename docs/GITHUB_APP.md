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

最初の小さな App PR で作成者、最新 SHA、CI、Codex の結果、イベント受信、PO の正式レビュー可否を確認する。レビュー完了と APPROVED は別に記録する。

## Issue 作成と通常コメント

[Issue 作成](https://docs.github.com/en/rest/issues/issues#create-an-issue)と [Issue への通常コメント](https://docs.github.com/en/rest/issues/comments#create-an-issue-comment)には Issues 書き込みだけを要求する。PR の会話には専用の `comment-pr` を使い、Pull requests 書き込みだけを要求する。既存の smoke と open-pr の権限は変わらない。

次のいずれか 1 件を request.json に保存し、対象リポジトリで `gh workflow run github-app.yml --ref main --json < request.json` を 1 回実行する。例の番号と本文は実際の対象に置き換える。議論を予定したタスクは ChatGPT で話し合い、結論と必要な質問を Issue に残す。

```json
{"operation":"create-issue","base":"main","title":"注文状態の表示を確認する","body":"PM（Dot）\n\n## 目的・背景\n注文の進捗を確認できるようにする。\n## スコープ\n注文詳細画面\n## 受入条件\n- [ ] 現在の状態を表示する。\n## 依存関係\nなし"}
```

```json
{"operation":"comment","base":"main","issue_number":"42","body":"開発担当：表示の確認が完了しました。"}
```

```json
{"operation":"comment-pr","base":"main","issue_number":"43","body":"開発担当：指摘箇所の修正と再検証が完了しました。"}
```

- `comment` は Issue 専用。投稿前に対象の種類と番号を確認し、投稿後に対象 URL とコメント URL を照合する。失敗時は GET（対象確認）・POST（投稿）と、取得できた HTTP ステータスを確認する。POST の応答検証に失敗した場合も投稿済みの可能性がある。
- Issue は開発タスクのテンプレートに沿って作成し、PM・PL の投稿は冒頭に実際の役割を明記する。担当者やラベルは別途設定する。
- 通常コメントは Issue と PR 共通の番号を先頭ゼロなしの正の十進文字列で指定する。送信前に対象と通知先を確認する。正式レビューには使えない。
- タイトルは単一行で最大 256、本文は最大 60,000（UTF-16 コード単位）。秘密情報を含めない。PR 専用入力は空欄にする。失敗時も投稿済みの可能性があるため、再実行前に投稿先を確認する。

ローカル検証は `node --test .github/app.test.mjs` と `actionlint .github/workflows/github-app.yml` で行う。

## PR の行単位コメントと返信

同一リポジトリ内の main 向け Open PR が対象。どちらも Pull requests 書き込みだけを要求し、承認や変更要求は送信しない。下の例から 1 件を選び、番号・最新 HEAD の SHA・対象位置または親コメント ID・本文を実際の値に置き換え、上記の手順で main から明示起動する。番号類は文字列で指定する。

```json
{"operation":"comment-line","base":"main","issue_number":"42","reviewed_sha":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","path":"src/資料.md","line":"21","side":"RIGHT","body":"開発担当：この条件では空の値も許容しますか？"}
```

- `path` は変更後のリポジトリ相対パス（削除ファイルは削除前）、`line` はファイルの 1 始まりの行番号。削除行は旧ファイルの LEFT、追加行と差分に表示された前後の行は新ファイルの RIGHT を使う。差分を取得できない場合や先頭 3,000 ファイル内で行を確認できない場合は投稿しない。

```json
{"operation":"reply-line","base":"main","issue_number":"42","reviewed_sha":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","comment_id":"5066553502","body":"開発担当：空の値は入力時に拒否します。"}
```

- `comment_id` は親コメントのリンク末尾 `#discussion_r` に続く数字。同じ PR の現在の HEAD に紐づく行コメントだけに返信できる。返信への返信や古い差分は対象外。
- 差分確認の前後と投稿後に HEAD と base を照合する。検査と投稿は一体ではないため、投稿後の再確認でも失敗し得る。GET の失敗を含め、再実行前には必ず PR 上で投稿の有無を確認する。自動再送はしない。
