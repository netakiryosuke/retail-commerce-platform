# #182 Cc前方migration隔離検証

[承認済み11列の設計](../../../../../../docs/PRODUCT_TEXT_CONSTRAINTS_CC.md) とV1〜V6を使う。信頼済み固定版PG17バイナリ（#205）で、既存のDBや実資格情報を使用せずに実行する。

```bash
python3 services/product-master/src/test/resources/cc-migration/verify.py /path/to/postgresql/17/bin
```

専用新規クラスタの一方でV1〜V5の試験RETIRED行にCcを含め、V6全体のrollbackと元値保持を確認する。別の新規クラスタでowner guardの拒否と既存有効raw値保持、成功後の11制約を実測する。実アプリroleの既存smoke SQLで64非NUL Cc×11列×3位置×INSERT/UPDATEの4224拒否を対象constraint名で照合し、103有効値のbyte完全一致、既存制約の回帰を確認する。実Flyway/Compose実行は既存CIで別途確認する（本fixtureは直接SQL実行、V6を単一TXで包む）。既存データの違反件数・運用migrationの実行/修正方針は未確認であり、データ補正・削除・実DB接続は行わない。
