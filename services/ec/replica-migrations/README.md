# #53 商品マスタ購読DDL（独立migration候補）

[POレビュー済み統合Demo設計](../../../docs/PRODUCT_REPLICA_DEMO_OPERATION.md)（#384）と[#116公開契約](../../../docs/PRODUCT_API_ERD_USECASES.md)、[EC物理ERD](../../../docs/EC_PHYSICAL_ERD.md)に基づく。 `V1__create_product_replica_tables.sql` は承認済み7表の列・型・NULL条件・PK・code UK（既存5表と同じC照合順序）を購読側に準備する独立migration候補であり、EC app Flywayの探索パスにもPOM・CIにも登録しない。source側CHECK/FK等の業務制約や新しい業務条件を追加しない。

## 適用前提（適用は未有効、既存環境で実行しない）

統合Demoの新規専用クラスタ・EC論理DBを独立確認する明示的なprovisioningの後に適用する。DB管理者/DB所有者、EC業務表所有者、購読表所有者、購読運用者、EC appは区別し、購読表所有者だけが所有する空の `product_master` schemaを先行準備する。購読表所有者は非superuser/非REPLICATION・他role所属なしで、DB所有者ではなくDB CREATE権限も持たず、EC appでもない。schema準備・role名・具体ACL・資格情報・接続/実行手順は次の運用設計/承認対象であり、本差分ではGRANT、role作成、schema作成、購読・publication・slot作成は行わない。

将来の専用実行手順は、対象クラスタ・DB・ownerを別途確認したうえで、同じセッションの非秘密な期待値 `ec_replica.expected_database` と `ec_replica.expected_owner` を指定し、SQLエラー時に必ず失敗する設定で一度だけ適用する。期待値は所有や接続先の証明そのものではない。schemaが空であることも事前に独立確認する。SQLは期待DB/roleの不一致、schema非所有者・DB CREATE等の過剰権限・source DB/EC app、既存のrelation/routine/type・publication/購読、非owner ACLを拒否し、7表を単一TXで作成する（全種別オブジェクトの網羅確認ではない）。意図しないdefault privilegeがあれば全DDLをロールバックする。既存表を上書きせず、再実行も失敗する。実適用記録・バージョン管理・運用権限は別途承認してから有効化する。

## 隔離検証

既存の [#371/#374/#379用runner](../src/test/resources/replica-partial/README.md) が新規の使い捨てPG17クラスタ内に別DB/roleと空schemaを用意し、このファイルをそのまま読んで適用する。従来[#359 verifier](../src/test/resources/replica-contract/README.md) のcatalog契約で7表全列/PK/UK/identity/非公開表不在を照合する。期待値欠損/違い、非owner・superuser・DB CREATE・事前schema ACL、過剰default privilegeとrollback、再適用拒否、専用ownerがDB CREATEを持たない状態での成功を実証する。SELECT限定ACLや購読運用権限の検査は従来通り合成roleに限る。単体Compose、既存volume、EC app Flyway、実運用ACL/資格情報/ネットワークは変更しない。
