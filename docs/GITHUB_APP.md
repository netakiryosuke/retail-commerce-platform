# 開発用 App の明示起動（#3 前半）

## 初回導入

1. PM が #4 の基準で別担当による設計・コードレビューを手配し、修正後の SHA を記録する。
2. PM・PO が初回のみ本人名義での作成と承認方法に合意したら、GitHub の Compare で main ← chore/github-app-workflow の SHA を再確認し、本人が「Enable manually reviewed pull requests through GitHub App」で PR を作る。本文はテンプレートに沿い、日本語で検証・独立レビュー・例外合意を記録し、Refs #3 とする。作成者本人は自己承認できないため、必要なら PO の明示承認を Issue に残す。CI 未整備などの未充足条件は PM・PO に相談し、合格扱いしない。条件確認後に PM が Squash merge する。既定ブランチへの導入前は dispatch できない。
3. 次の鍵管理を完了してから、権限のある担当（起動できなければ PM）が Actions → GitHub App → Run workflow で main と smoke を選ぶ。実行者・ref・結果を記録する。UI は write 権限、API は Actions write が必要。読み取り成功だけでは起動権限を証明できない。

## 鍵管理（導入前に PO が確認）

dispatch は任意 ref を指定できる。ジョブは main の初回実行のみ許し、起動時の固定 SHA から検証コードだけ取得する。別 ref の改変版はこの条件自体を削除できる。repository secret は別 workflow からも利用できるため、既存 APP_PRIVATE_KEY が残る限り鍵は隔離されない。

- 利用プランを確認し、Environment github-app-main の Selected branches and tags で branch main のみ許可（タグなし）。main の変更と管理者権限を制限し、可能なら実行承認も設定する。main の他の workflow も同じ環境を指定できるため変更をレビューする。
- 専用 App の新しい鍵をこの環境だけの MAIN_APP_PRIVATE_KEY に登録し、旧鍵を失効、旧 repository secret を削除する。組織・リポジトリに同名の鍵を置かない。既存の変数 APP_CLIENT_ID は維持する。環境制限が使えない場合は起動を保留し、信頼済み別リポジトリへの隔離を別途設計する。
- 対象は当該リポジトリのみ。[公式 action](https://github.com/actions/create-github-app-token/tree/v3.5.0) の既定の対象範囲と終了時失効を利用。smoke は Metadata read で非公開リポジトリの一致のみ確認する。PR は Contents read と Pull requests write（Metadata read は付随）。App に Actions write は不要。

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
