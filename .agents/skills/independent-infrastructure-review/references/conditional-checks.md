# 条件付きの確認事項

以下は調査のきっかけであって、一律にblockingとなる規則ではない。異なる設計の前提を確認し、対象の実害と一次仕様を根拠とする。

- count/for_each：単一リソースやmodule全体の無効化と部分無効化を区別。値から作成可否を導出する案と明示フラグ、nullable objectには可読性・重複管理のトレードオフがある。内部count・フラグ削除・null・objectのいずれも常に要求しない。
- 名前・共通prefix：異なる用途の名前を無理に共通化せず、一貫する命名部分の分離自体は問題にしない。
- IAM・サービス間bucket policy：principal、action、resource、サービスのアクセス前提、権限の最小化、管理者操作や管理の分散を確認する。バケットポリシー全面禁止ではない。
- moved/state：意図外create/destroy、旧定義の残存、利用者・全環境への移行適用を確認。コードを書き終えたことだけでmovedを削除しない。ブランチの同期方法はプロジェクトのGit規約と差分保全による。
- AWSアカウントと環境の境界を区別。共有resource、既存SG ID・IPリストなどの配置は管理主体と利用要件によって決める。
- JSON/型：encode/decodeの境界、concatの要素型、テンプレートのエスケープを確認する。
- リリースのselector：未定義入力・誤字・正規表現の末尾、判定変数と実際の制限、停止理由を確認。既存仕様を知らずに分岐が不具合だと断定しない。
- 容量、稼働台数、LB/TG：見積・アクセス条件・起動条件・環境を確認。値が大きいことや停止中というだけで削減を要求しない。可読性改善は条件が冗長な場合に限定する。
- DB/provider version：サポート期限・互換性と運用前提を確認。最新版や過去の特定バージョンに固定しない。
- Kafka/MSK：topic追加頻度、中央管理か個別管理か、partition等各topic要件に対応した設定を検討する。
- clientへ不要な管理権限や資格情報を渡さない。標準的な外部設定契約を確認する。
- S3 Ownership/ACL：現在のproviderと所有権・ACL設定の対応を確認する。別moduleの同名booleanに意味を無条件に転用しない。
- 認証サービスのhealth check：タスク側のURL・ポート、TargetGroupの接続先、対象バージョンを合わせて確認する。
- 仮置き値と後続Issueの説明は残し、説明文の不足だけで一律必須修正にしない。
- AIのレビュー案も実在するタグ・バージョン・差分文脈で確認。説明文と設定値を混同しない。

## Terraform仕様を確認する一次資料

- [入力変数](https://developer.hashicorp.com/terraform/language/values/variables) ：defaultは他の設定値からの導出を置く場所ではない。入力量と導出値の役割を分け、version固有の型/nullable仕様を確認する。
- [Strings and templates](https://developer.hashicorp.com/terraform/language/expressions/strings) ：文字列補間やdirectiveを意図せず評価しないようエスケープを確認する。
- [Refactoring modules](https://developer.hashicorp.com/terraform/language/modules/develop/refactoring) ：movedによるstate移行と利用者のupgrade、移行完了を確認する。
- [Lifecycle](https://developer.hashicorp.com/terraform/language/meta-arguments/lifecycle) ：ignore_changesは作成時と更新時の管理を区別し、外部管理者と再作成の影響を確認する。

## 差分トリガー

module引数・tfvars・locals・output、count/for_each/null/object、環境・名前・変数の参照、data参照、IAM/resource policy、lifecycle/ignore_changes/moved、JSON/template、Actions入力・リリース対象とタグ、health check、監視フィルタ、capacity。語の一致ではなく設定と実害の一致を確認する。
