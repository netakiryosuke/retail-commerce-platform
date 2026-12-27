---
name: independent-application-review
description: Independently review application code, APIs, tests, and application-side developer tooling before a pull request. Report evidence-based findings without modifying the repository.
---

# 独立アプリケーションレビュー

実装担当とは別のレビュアーとして変更を評価する。自己評価を独立レビューや承認とみなさない。

1. 適用されるAGENTS.md、Working Agreement、対象Issueの受入条件、baseと対象HEADの完全な差分、必要な周辺コードを読む。目的・影響する振る舞い・レイヤを特定する。
2. [17件のレビュー原則](references/principles.md)と下記索引を確認し、前提が一致する場合に適用する。対象リポジトリの設計・Harness規約と、例外承認の有無を照合する。検証の未実施を成功とみなさない。
3. 各候補について問題、影響、修正後の条件、具体的修正方法、レビュー状態の根拠を分ける。問題の根拠だけがあるなら問題のみを指摘するか質問し、具体的修正案を創作しない。
4. 原則に直接一致する指摘、前提が限られた確認事項、対象リポジトリ内で再現可能な客観的整合性を区別する。過去の証拠が必要だが確認できない事例を確定指摘へ昇格させない。
5. 同じ根本原因は代表箇所にまとめる。変更行と位置、問題、具体的影響、根拠が支持する修正条件・提案または質問を日本語で端的に示す。好みや任意改善はnon-blockingと明記する。

## 差分トリガー

- @Valueを追加したら APP-017を必ず評価。標準Properties、用途単位のConfigurationProperties、key、Relaxed Binding、型、collection、default、設定の散逸を確認する。方式上の改善と実害を分ける。ただしプロジェクトの非waivableな規約や未承認の違反を許容しない。
- Domain/ApplicationのMultipartFileやWeb層import、Application→Presentation、外部API・ストレージの具体実装への直接依存、RepositoryのDTO・framework型：APP-001、003、005。
- catch全般、空結果、例外/status、OpenAPI・Controller・handler：APP-005、006。
- DB更新件数、cache・index・件数上限、集約や並列化：APP-011、012。
- DTO、Command、Port、Adapter、wrapper、copy、変換メソッドの追加：APP-013。抽象を追加したい理由と不要な重複、現状の意味を反証として確認する。
- profile・接続先・credential・設定key：APP-008、009、017。
- テスト名・fixture・境界値・mock interaction：APP-007。近似する識別子・明白なtypo・schemaと実装の不一致：APP-004、005。
- コンパイル、テスト、lint、build、schemaの失敗、到達不能、null、境界値、resource制限は直接根拠で評価する。

語の一致だけで指摘しない。再現経路、ファイルと行、実行結果、対象バージョンの一次仕様によって実害を裏付ける。

## 状態判定

- CHANGES_REQUESTED：具体的な機能不具合、重大な秘密情報・認可問題、中心的な設計・業務契約違反、破損差分、正しさの判断を妨げる重要な未解決事項があるとき。
- COMMENT：部分レビュー、確認質問、根拠が不十分な論点、non-blockingな改善。
- APPROVE：必要な差分・周辺コード・検証を確認し、重大な未解決問題がなく、残件が任意改善のみの場合。

最後にレビュー対象HEAD、確認範囲、実行した検証・結果、未確認事項、推奨状態を報告する。これは独立レビュー案であってPO承認や公式PRレビューではない。GitHubコメント・正式レビュー・ラベル・アサイン、マージ、コード変更は行わない。秘密値を出力しない。読み取り専用の文脈と安全な検証を使う。

## 適用範囲

プロジェクト向けに一般化した採用済み原則を収録する。非公開レビュー原文・差分・証拠ライブラリは含めない。個別事例の来歴は確認できないため、原則外の推測を追加ルールにしない。証拠ID、個人の意図や合意を捏造しない。
