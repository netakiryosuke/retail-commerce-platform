# #53 公開レプリカ7表のカタログ契約検証（試験専用）

正本は #116 の [公開契約](../../../../../../docs/PRODUCT_API_ERD_USECASES.md)、[EC物理ERD](../../../../../../docs/EC_PHYSICAL_ERD.md) と [ECデータモデル](../../../../../../docs/EC_DATA_MODEL.md)。このfixtureは **新規使い捨てPostgreSQL DBのみ** を対象とし、現行Flyway、#353 role-isolation fixture、既存サービス設定、実運用DB/ACL、CI、POM、例外台帳は変更しない。

- `subscriber-schema.sql` は購読先の形状見本のみ。7表の列型・NULL条件・PKを固定し、ERDで明示されたcode UKは維持。sourceの業務CHECK、FK、税率期間重複、heartbeatの値・鮮度や運用ACLを追加しない。テーブル所有者は試験専用owner、既定REPLICA IDENTITY DEFAULT。
- `verify-catalog.sql` はカタログのみ読取。subscriberは7表完全一致と非公開リソース/追加リレーション不在、sourceは実V1〜V3の公開5表と非公開3表の存在を確認する。両方の公開5マスタ表で、列と同じ照合順序の単一codeに対する有効な非部分・非式UNIQUE indexを確認する。sourceのtax/heartbeatは未実装なら明示的にPENDINGを出す（存在した場合は同契約で照合）。V4の未マージ候補を転写しない。publication/subscriptionがあれば失敗する。
- この検査で確認するのは列/型/NULL/PK/code UK/既定identity等の形状まで。sourceへのEC runtime接続拒否、subscriber書込拒否、初期/継続同期、slot/再起動/停止復旧、公開列の実publication、heartbeat更新・閾値は後続の実PG隔離fixtureで検証する。#53完了の証跡ではない。

## 隔離DBで再実行する場合

既存サービスのDB・接続情報を使わない。専用の新規PostgreSQL17クラスタを起動し、そのクラスタだけで以下を準備する。DBは外部へ公開しない。

1. source DB `product_master` は現行商品基盤の初期化/実migrationをその隔離環境に適用し、`product_master_owner` で検証する。sourceのfixtureには独自の表定義を作らない。
2. subscriber DB `ec_subscriber_contract_fixture` を、権限昇格・role membershipのない専用role `ec_subscriber_fixture_owner` の所有で空のまま作る。通常EC DBは使用しない。
3. 両DBに、初期化時に生成した個別のランダム64桁小文字16進文字列をDB設定 `replica_contract.fixture_marker` として設定する。各接続では初期化時に保持した同じ値を `replica_contract.expected_marker` として指定する。markerとDB/roleの不一致時はDDL前に停止する。
4. ownerとして `ON_ERROR_STOP=1` でsubscriberへ `subscriber-schema.sql` を実行する。次に各DBのowner接続で `replica_contract.mode` をそれぞれ `source` / `subscriber` に設定して `verify-catalog.sql` を実行する。
5. sourceの不足表はPENDINGとして残る。終了時に新規作成した専用クラスタのみを停止・破棄する。既存volume/ネットワーク/role/DBを削除しない。

本fixtureは自動起動・既存接続・本番DDLとして利用しない。初期化時の所有者証明を失った場合は作業を中断する。
