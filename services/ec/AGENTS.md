## Code Review Rules

#68 の一時除外は業務 Domain が存在しない間だけ許可する。#54 または先行する最初の業務 Domain 実装 の PR で `layered.domain-dependency` が無効のままなら指摘する。同じ PR で除外を削除し、実クラスの検出、意図的な依存違反の拒否、全規約の検査成功を確認する。
