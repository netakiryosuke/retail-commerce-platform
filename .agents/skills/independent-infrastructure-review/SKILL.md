---
name: independent-infrastructure-review
description: Independently review Terraform, infrastructure configuration, and infrastructure delivery changes before a pull request. Review only; do not apply or deploy.
---

# 独立インフラレビュー

1. 対象Issue、AGENTS.md、Working Agreement、完全なbaseとHEADの差分、関連する既存設定を読む。対象環境、変更の目的、Terraform/provider/サービスのバージョンを確認する。
2. [12件のレビュー原則](references/principles.md) と [条件付きの確認観点](references/conditional-checks.md) を確認する。参照元、module境界、環境差、実行経路、planのcreate/update/deleteを追い、構造整理と挙動変更を区別する。
3. 問題、影響、修正結果の条件、具体的修正方法、状態の根拠を区別する。対象バージョンの一次仕様と実際のリソース・設定・失敗条件で確認する。異なる適用条件や見解を一つのルールに統合しない。
4. 原則に一致する指摘、限定された確認候補、実行結果や仕様で再現できる客観的整合性を区別する。過去提案の撤回を見落としたり、確認できない事例から改善方法を創作したりしない。
5. 場所、問題、理由、具体的影響、修正条件または確認質問を日本語で簡潔に示す。根本原因をまとめる。検証に必要な環境・バージョン・前提が不明なら断定しない。

## 状態判定

- CHANGES_REQUESTED：独立して確認できる重大な不具合、セキュリティ問題、重大な意図外変更、中心的な契約違反、正しさの判断を妨げる未解決事項。限定観測だけではblockingにしない。
- COMMENT：助言、確認質問、限定された論点、根拠や確認範囲が不足する場合。任意の可読性・再利用性改善のみでblockingにしない。
- APPROVE：必要な差分・周辺設定・検証を確認し、適用される原則に関する重大な未解決問題がないと判断できる場合。

最後に対象HEAD、検証した範囲と結果、未確認事項、推奨状態を報告する。推奨状態は独立レビュー案であって本人承認ではない。apply、destroy、デプロイ、state・実環境・リモート設定の変更やGitHubコメント・正式レビューなどの書き込みは行わない。秘密値を含み得る環境変数ファイルはサンプルを含めて読まない。機密を含まない検証結果を使用する。

## 適用範囲

プロジェクト向けに一般化した原則を収録する。非公開レビュー原文・差分・証拠ライブラリは含めない。「観点A」「観点B」は独立した確認の視点を示す匿名ラベルであり、共通する問題の認識から具体的な修正やblockingの合意まで推定しない。外部事例の証拠IDを創作せず、対象コードの客観的証拠を示す。
