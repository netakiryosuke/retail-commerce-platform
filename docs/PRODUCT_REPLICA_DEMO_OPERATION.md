# #53 統合Demoの商品マスタ論理レプリケーション運用設計

**PL（Dot）｜詳細設計候補。** [提案](https://github.com/netakiryosuke/retail-commerce-platform/issues/53#issuecomment-8285881390) に対する2027-01-01 16:59 UTCの[PO方針確認](https://github.com/netakiryosuke/retail-commerce-platform/issues/53#issuecomment-8286157197)（「はい、いいと思います」）に基づく。本書はその方針を実装前にレビューするための設計候補であり、具体的ACL・秘密供給・構築操作を承認するものではない。

## 目的と範囲

[商品基盤の公開契約](PRODUCT_API_ERD_USECASES.md)（#116）、[商品・価格・税・在庫設計](PRODUCT_PRICE_TAX_INVENTORY.md)（#15）、[EC物理ERD](EC_PHYSICAL_ERD.md)、[ECデータモデル](EC_DATA_MODEL.md)、[AWS設計](AWS_DEPLOYMENT.md)を前提にする。既存の単体起動Compose（商品基盤とECの個別PG/volume）は維持し、統合Demoのみ新規専用PostgreSQL 17クラスタ・永続volume内に商品マスタとECを別論理DBとして置く。PGは外部公開せず、業務アプリ間の直接DBアクセスを許可しない。

商品側からEC側への一方向のpublication/subscriptionのみ。両DBの完全修飾名、列名・型・NULL条件・PK、codeのUKは既存#116/EC物理ERDと一致させる。公開対象は `product_master` schema内の `products`、`skus`、`brands`、`product_categories`、`tax_classifications`、`tax_rates`、`replication_heartbeats` の7表と承認済み列だけを明示登録し、追加列・追加表を自動公開しない。原価・監査・冪等記録その他の非公開情報は対象外。DDLは複製されないためsubscriber先行の互換移行とする。業務廃止の物理DELETEは新設しない。

## 権限の境界

| 主体（役割の呼称。実DB role名ではない） | 役割と境界 |
| --- | --- |
| 商品DB/表所有者・migration | 既存の所有者分離を維持。承認済み7表・列のpublicationを作成する責任主体 |
| 商品側接続用replicator | 初回コピー・継続同期専用。商品DBへの必要接続、公開表の読取以外の業務権限を持たせない。EC runtimeへ資格情報を渡さない |
| 商品側heartbeat writer | heartbeatだけを更新する専用主体。原価・業務マスタの変更、購読・EC側書込には使わない |
| ECの購読表所有者 | EC業務表所有者・購読運用者・runtimeとは分離。公開レプリカschema/7表を所有 |
| ECの購読運用者 | 非superuserで購読の作成・停止/再開・更新・解除を担当。EC appとは分離し、商品側へ直接接続する権限は持たない |
| EC runtime | EC自身の業務DBを使用し、公開7表はSELECTのみ。商品DB CONNECT/REPLICATION、購読所有者への権限昇格、レプリカ書込は禁止 |
| DB管理・監視 | 初期構築と所有確認、同期/slot監視・異常時判断。監視に必要な非秘密状態だけを扱い、接続文字列・秘密をアプリやログへ渡さない |

[隔離検証 #379](https://github.com/netakiryosuke/retail-commerce-platform/pull/379) では、PG17の非superuser購読運用者に購読DB CREATE、`pg_create_subscription`、購読schema USAGE、購読表所有者へのSET ROLE（INHERIT/ADMINなし）を与え、`run_as_owner=false` で実同期・停止復旧した。SET ROLE剥奪時のapply失敗と復付与時の回復、runtime/購読運用者の接続文字列読取拒否も実証した。これは実装候補の最小権限を検証する根拠であり、実環境のGRANT、role名・所有者移行・監視接続を確定しない。[PG17 security](https://www.postgresql.org/docs/17/logical-replication-security.html) の通りpublication列選択を悪意あるsubscriberに対するセキュリティ境界とはみなさない。運用主体を信頼境界とし、実環境のACL・接続経路・秘密配送/ローテーション・TLSを別途検証する。

## 鮮度と販売の境界（PO確認済みの方針）

商品側の専用writerは5秒ごとに `replication_heartbeats` の時刻と単調watermarkを更新する。ECは購読済みheartbeatの時刻を用いて鮮度を判定する。全7表の初回同期ready、必要な商品/SKU・税等の確定版が同じ整合した読取で確認できること、明示的な同期障害がないことを共通の前提とする。heartbeatは同期の進捗を示すもので、業務エンティティのversionを代用しない。

| 状況 | 新規価格確定・新規販売 |
| --- | --- |
| 遅延10秒以内 | 上記前提を満たすときのみ許可 |
| 10秒超〜60秒以下 | 警報。必要な版を確認でき、明示的な同期障害がない場合に限り継続 |
| 60秒超 | 停止 |
| 初回同期未完、購読停止・同期障害、heartbeat欠損、必要版欠損、状態を確認不能 | 時間の猶予なく拒否 |

初回同期完了前のデータを公開・販売しない。復旧時も全7表ready、heartbeat・必要版・障害解消の確認なしに受付を再開しない。既成立注文の確定済み価格・税・ポイント等の取引snapshotは更新しない。既存の注文/出荷/返品の業務契約を変更するものではない。

**詳細未確定／独立検証対象：** 単一の固定stream識別値、同じ行への原子的な単調増分（DB再起動で初期化しない）、時刻取得の基準、複数writerの排他、時計逆行/未来時刻・overflow・DB復元での失敗閉塞、writerの最小書込ACLは実装候補として検証する。これらの具体値・方式を本書により確定したとは扱わない。必要版の選択は既存の各UC/価格・税の設計を正本とし、対象版が不明なときの代替取得や古い版へのfallbackを追加しない。

## 初回構築・再起動・復旧

1. 明示的な運用手順で新規専用クラスタ・volume・別DB・所有者を確認する。既存の各単体volumeを自動統合・移行しない。
2. 商品側の実migrationと、EC側の専用所有者による購読先7表のDDLを適用する。公開列・型・PK・UK、所有者・非公開表不在・ACLを照合する。
3. 商品側の明示publicationを作成し、同一クラスタ制約に従ってlogical slotを先に作成する。EC側で指定slotと `create_slot=false` を用い、空の購読表へ初期コピーする。対象DB/所有者/slot/publication/購読の整合を検査し、既に存在する不明な資源を上書きしない。
4. 初期同期の全表readyとheartbeat/必要版を確認してから販売を有効にする。失敗は運用に通知し、起動成功だけで販売許可とはしない。
5. 通常の停止・再起動は永続volumeとslot/購読を保持する。slot喪失・異なる既存slot・復元不整合・WAL滞留異常は販売停止と手動判断。再同期・移行・廃止で既存DB/slot/volumeの自動削除を行わない。実データ削除や既存環境の変更は別途明示承認後に限る。

WAL滞留・disk・同期遅延/障害の監視は必要。slot/WAL容量・具体的警報経路・再同期/復元手順・秘密供給・TLS・接続設定は独立実測と承認を要する。AWSへの適用・課金操作、実資格情報の作成/取得、既存DB設定変更は本設計の承認範囲外。

## 実装分割と検証ゲート

- 購読DDL・専用所有者のスライス：[#359](https://github.com/netakiryosuke/retail-commerce-platform/pull/359) のカタログ契約を正本のERDと照合して再利用し、専用所有者・SELECT限定境界を実DBで確認する。test-only DDL/guardを運用DDLとしてそのまま取り込まない。既存ECのapp Flywayが購読表を所有しない構成を別途確認する。
- heartbeat writerのスライス：5秒周期と単調性/時刻/再起動時の動作、専用roleの他表アクセス拒否を実PGで検証する。具体stream・生成方式・ACLを検証しレビュー後に採用する。
- ECの販売前提スライス：全7表ready・購読状態・heartbeat・必要版の一貫した確認、10秒/60秒の境界値と明示障害・欠損時の即時拒否、復旧と既成立snapshot不変を各該当UCの実装で検証する。公開HTTP契約や業務AS署名の変更を本書で追加しない。
- 運用統合のスライス：専用新規環境に限定した手順、実資格情報なしの隔離検証、権限・TLS/秘密供給・WAL/復元設計のレビュー後、手動認可された初回構築と再起動/復旧の実証へ進む。

既に [#371](https://github.com/netakiryosuke/retail-commerce-platform/pull/371)、[#374](https://github.com/netakiryosuke/retail-commerce-platform/pull/374)、[#379](https://github.com/netakiryosuke/retail-commerce-platform/pull/379) の実PG隔離試験で公開7表の初期/継続同期、権限分離、合成時刻・版による失敗閉塞、非superuser購読運用を検証済み（[試験手順](../services/ec/src/test/resources/replica-partial/README.md)）。実際の5秒ジョブ・10/60秒判定の業務接続、運用設定・実資格情報、実Demo統合を実施済みとは扱わない。

本書の詳細設計PRは独立レビュー・CI・POレビューを経てから実装を開始し、各運用設定の未決部分はその承認前に有効化しない。
