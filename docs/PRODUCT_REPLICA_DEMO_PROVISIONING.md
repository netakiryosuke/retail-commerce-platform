# #53 統合Demoの購読provisioning・専用writer運用接続案

**PL（Dot）｜未承認の運用詳細提案。** [#384運用設計](PRODUCT_REPLICA_DEMO_OPERATION.md)、[PO確認済みwriter方式](https://github.com/netakiryosuke/retail-commerce-platform/issues/53#issuecomment-8287375489) と実装済みの [#388購読DDL](../services/ec/replica-migrations/README.md)・[#394 writer core](../services/product-master/replica-heartbeat-writer/README.md) を前提とする。ここで提案する接続ライブラリ・独立プロセス・role名/ACL・秘密配送・TLS・provisioning/復旧手順は新規検証/POレビューを要する。本書の設計レビューは実環境作成や権限・費用・秘密の変更を許可しない。

## 合意済み範囲と現状

統合Demoだけを新規専用PG17クラスタと永続volumeに構築し、商品・ECは別論理DB、公開7表・列は#116契約のまま、原価等非公開、EC appのsource接続/replica書込不可とする。固定stream `product_master_public_v1` を初回だけwatermark=1で用意し、専用writerは5秒ごとに既存行だけを原子的に更新する。欠損・上限・時刻逆行・同期不良は失敗閉塞、自動INSERT/再初期化なし。10秒超の警報、60秒超の新規価格確定/販売停止、遅延10秒以内は全前提を満たす場合のみ許可、10秒超〜60秒以下は全7表ready・heartbeat有効・必要版確認・明示障害なしの場合のみ継続（欠損・障害・確認不能には時間猶予なし）、既成立snapshot不変は変更しない。

現在の商品・ECの [単体Compose](../services/product-master/compose.yaml)・[単体Compose](../services/ec/compose.yaml) はそれぞれ別PG17.12/volumeを持つ。商品はownerのone-shot Flyway後appを起動、ECは `ec_app` にDB CREATEがありapp FlywayでEC schemaを作成する。現行単体起動を変更せず、統合Demo用の別構成を新設する案とする。購読DDLは専用非DB所有者・DB CREATEなしの空schemaを要求するため、EC app Flywayへ組み込まない。

## 新規統合Demoのrole境界案

以下は非秘密の**候補role名と最小能力**であり、実際のGRANTやrole作成はまだ行わない。既存商品owner/app/cleanupの役割は維持する。

| 主体 / 候補role | 対象・能力の提案 |
| --- | --- |
| DB bootstrap管理者 | 新規専用cluster/DB/role、所有者・TLS・ACL・slot初期化だけを担当。アプリ/定期ジョブにsuperuserを渡さない |
| `product_master_owner` | 既存source DB/migration/表所有者、明示publication・初回heartbeat seed。通常writerに使わない |
| `product_master_replicator` | LOGIN + REPLICATION、商品DB CONNECT/schema USAGE/明示公開7表SELECTのみ。EC DB・private3・書込不可 |
| `product_master_heartbeat_writer` | LOGIN、商品DB CONNECT/schema USAGE、heartbeat3列SELECTとwatermark/published_at列UPDATEのみ。INSERT/DELETE/stream変更、他表/EC DBアクセス不可 |
| `ec_db_owner`、`ec_owner` | DB管理とEC業務schema/migrationの所有分離案。EC appの既存Flyway/必要ACLを別スライスで確認し、新規統合構成だけone-shot owner migration→専用app起動を検討 |
| `ec_replica_owner` | NOLOGIN、購読schema・7表のみ所有、DB CREATE/他role所属/業務schema所有なし。bootstrap管理者が対象を確認してそのroleで独立DDLを適用 |
| `ec_subscription_operator` | LOGIN・非superuser、EC DB CREATE/`pg_create_subscription`、購読schema USAGE、replica ownerへのSET ROLEのみ（INHERIT/ADMINなし）、`run_as_owner=false`。商品DB CONNECT/既存app ownerへの所属・直接表SELECTなし |
| `ec_app` | EC業務に必要な権限・購読7表SELECT限定。source CONNECT/REPLICATION/購読owner所属・秘密catalog読取禁止 |
| 監視・運用 | 監視に必要な非秘密の購読/slot/遅延状態のみ。管理資格情報やDocker socketをEC appへ渡さない |

PG17のpublicationには個別購読者向けACLがないため、列制限を悪意あるreplicatorへの境界とは扱わない。専用接続用roleを信頼運用主体として管理し、別publicationや他の非公開資源を公開しない。新規専用cluster内では対象DBのPUBLIC CONNECT/TEMP/CREATE等の既定権限を明示的に取消し、他DB（管理用DB・template等を含む）もPUBLIC経由の接続を許さない。schema/public・表・routine等のPUBLIC権限と所有者別default privilegesを事前照合して不要な付与を除去し、許可したrole/DB/資源だけを個別付与する。意図しないrole membership・継承/SET ROLE・既存権限を拒否する。既存環境側の権限変更は本提案の対象外。購読ownerの能力とSET ROLE分離は#379で実証済みだが、このrole名・ACL・EC所有者変更は候補である。heartbeatの列ACLはstorage行単位制約ではなく、専用writerが承認済み固定stream以外をbindしないことを検証する。

## Writer接続adapter・監督プロセス案

- [writer core](../services/product-master/replica-heartbeat-writer/heartbeat_writer.py) の `Transaction.execute/commit` を実装する独立Python adapterを同ディレクトリへ追加する案。**Psycopg 3のRawCursor**（[公式](https://www.psycopg.org/psycopg3/docs/advanced/cursors.html)）は既存SQLのネイティブ `$1` をそのままpositional bindできる。SQL置換・文字列連結・psql subprocess/出力解析より明示的なtransaction境界を選ぶ。固定バージョン/配布元/checksum・libpq等の脆弱性・依存追加レビューを実施してから採用する（本書では依存追加なし）。
- 許可する非秘密設定は単一の内部DB hostname/port、固定dbname=`product_master`、専用writer role名、期待する一意のdemo deployment ID、専用CA file参照、秘密file参照、有限timeoutのみ。汎用DSN/任意SQL/複数host/default接続・環境変数からの暗黙上書きは不可。必須値が欠落/不正なら接続せず終了する。秘密は信頼された供給元の私有read-only fileから取り出し、値をCLI引数・環境表示・ログ・イメージ・Gitへ渡さない。実秘密供給/rotation方式はPO判断後に実装。
- 接続はtickごとに専用1接続・autocommit=false。TLS相手確認に加え、同一物理接続/transactionで `current_database`、`session_user/current_user`、期待role能力、手動bootstrapが設定した非秘密deployment ID（DBレベル設定の由来も照合、単なるsession設定ではない）、対象DBのowner/schema契約を確認する案。接続先の証明にDB名だけを使わない。deployment IDは同一DB/volumeの誤接続対策であり、backup/cloneにも複製されるため、復元世代の独立証明ではない。復元・再構築後は当該DB/volume外の信頼済み運用記録による世代・復元対象・直前水位の照合と運用者の明示確認を必須とし、確認できるまでwriter/販売を停止する。catalogの必要列が非特権roleで読めない場合は権限を拡大せず別の検証方法を提案する。
- `RawCursor.execute(既存advance.sql, (固定stream,))` のRETURNING件数（最大2行を取得して判定）をcoreへ返す。1行のみcoreがcommitし、0行/複数行/SQL例外/通信障害/commit不明は成功にしない。未commitはrollback、接続closeは必須。例外を握り潰さず結果を固定エラー種別として報告し、接続文字列・生例外/秘密は出力しない。再試行ループ/接続pool/自動INSERTは不要。
- 初期timeout候補は connect 3秒、lock 1秒、statement 2秒（statement内timeの上限）、stop/close監視10秒。遅延・通信断でcommitまでをstatement timeoutだけで保証できないため、TCP/プロセスの有限監視も実測して確定する。処理が5秒を超えたら既存coreで予定時刻を飛ばし、短間隔catch-upしない。
- 将来の専用非root単一プロセスは明示的な運用起動後のみ `run` を呼び、SIGTERMで停止要求→進行中transactionの終了/rollbackを有限に待つ。異常終了は固定種別を監視へ通知し、auto-restart/retryや二重起動させず（同一専用環境で単一インスタンス起動を保証し、同時起動要求の二方目を拒否する仕組みを実装前に別途検証）、運用判断で再開する案。通常Demo停止後は同じvolume/slot・同一streamから再開する。writerのhealthは販売許可そのものではない。明示障害/状態確認不能をEC側の販売前提に即反映する具体的な非秘密状態伝達はEC readiness実装で別レビューし、Docker socket/source接続をECに渡さない。この連携前に新規販売を有効化しない。

## TLS・初期構築・復旧手順案

内部DB DNSをSANに含む専用CA/server証明書を新規Demoに用意し、全TCP DB接続はTLS `verify-full` とSCRAM-SHA-256、対応検証後に `channel_binding=require` を採用する案。DBポートをホスト・外部公開せず、専用内部ネットワーク、pg_hbaをDB/user/接続元別に制限し、許可外拒否で締める。専用replicatorは論理購読対象のproduct_master DBだけに接続し、物理複製用pseudo-database `replication` への接続は明示拒否する。REPLICATION属性だけで物理replication/base backupを許可しない。subscriber→同一cluster source接続もTLS照合できる内部hostnameを用いる（[PG17 TLS](https://www.postgresql.org/docs/17/libpq-ssl.html)）。サーバー秘密鍵・writer/replicator/app各資格情報を分離し、共有しない。PG17の非superuser購読では `password_required=true` を維持し、接続情報にreplicatorの秘密を保持し得るため、`pg_subscription.subconninfo` やそのバックアップ/ログ/設定の閲覧・取扱を運用に限定する（[PG17 CREATE SUBSCRIPTION](https://www.postgresql.org/docs/17/sql-createsubscription.html)）。conninfoを含むSQL文・生例外・エラー文脈・DEBUG/trace・server statement/errorログ・CI/artifactへの出力を禁止し、合成秘密で非出力を検証する。実conninfo生成・秘密配送や必要なログ設定は独立レビュー対象。

1. 通常の単体環境とは別project/専用新規volumeを手動で選定し、実名・所有ラベル・DB接続先・TLS/設定・一意のdeployment IDを照合する。既存同名/空でない/不明な資源に遭遇したら中断し、自動移行しない。
2. 管理者だけが別DBとrole/ACLを準備。商品V1〜V5の実FlywayとEC業務migrationを実所有者で適用、購読専用ownerに空schemaだけを用意して[#388独立DDL](../services/ec/replica-migrations/README.md)を適用する。7表契約・owner・非公開・ACLを検証。実適用記録は別承認。
3. 商品ownerが新規と確認した空のheartbeat表で、固定stream・初期watermark=1・DBの文開始時刻の行を一度の手動transactionでINSERTする。既存行なら拒否し、通常再起動/不明なseed結果/復元時に再実行しない。writerにはseed権限なし。
4. 商品ownerが明示publication、DB bootstrap管理者がsource側logical slotを先に作り、EC購読運用者が対応するEC subscriptionを `create_slot=false, copy_data=true, run_as_owner=false` で空の購読表に対して準備する。既存slot/購読/表の同一性や履歴が不明なら停止する。全7表ready・heartbeat/必要版・障害なしを確かめるまで販売停止のまま、writerを明示起動する。
5. 通常再起動はvolume・slot・購読・watermarkを保持する。WAL/slot/disk閾値は負荷・停止時間を測って上限を別途決定する。slot喪失、時計逆行、backup復元で世代/水位の逆行、資格情報不明なら販売停止し、当該DB外の信頼済み運用世代記録/確認と手動の整合・再同期を検証（cloneの同じdeployment IDや旧水位を根拠に無条件に継続/seedしない）。自動drop/truncate/再構築・既存volume破棄は禁止。廃止は対象同一性・無処理を確認し個別承認された手順でのみ実行。

## 実装・隔離試験の順序（運用前のゲート）

| スライス | 必須検証 |
| --- | --- |
| 専用adapter/監督 | 固定SQL/bindの1行commit、0/複数/SQL/commit不明/timeoutの失敗閉塞、rollback/close、秘密非出力、5秒非重複とSIGTERM・異常時停止、同時起動要求で二方目のwriter起動が拒否されること。TLS接続の成功、誤CA/SAN/plaintext・誤DB/role/deployment ID、接続先省略/環境注入の拒否 |
| 新規Demo provisioning | 実PG17.12の新規専用DB/合成秘密/内部TLS fixtureで実migration/owner、明示7列publication/購読DDL/ACL、seed二重実行拒否、既存不明資源で中断、source CONNECT/replica書込/原価/接続文字列拒否、PUBLIC/他DB/role継承の余分な権限不在、replicatorの他DB接続・物理replication/base backup拒否、合成conninfoがstatement/error/trace/serverログに出ないこと。既存#388/#394試験も維持 |
| 同期/EC readiness | 実writer 5秒tickからheartbeat反映、初期7ready、10/60秒・明示停止/欠損/版不一致/確認不能で拒否、復旧、成立済snapshot不変。監視からの非秘密状態伝達と販売停止を実UCで確認 |
| 運用復旧 | 同一volume restartでwatermark/slot/購読継続、秘密rotation/TLS更新、接続断/権限剥奪/slot WAL上限・復元不整合の警報と停止、同じdeployment IDを持つcloneでも独立世代記録なしではwriter/販売が再開しないこと、手動再同期。別実環境の資源は触れない |

PO確認事項：①新規専用Demoのみ上記role境界案、EC owner分離は既存単体に波及させず別スライスとするか。②独立Psycopg adapter＋固定入力/秘密file、TLS verify-full/SCRAM、有限timeout実測案を採るか。③明示起動/異常終了時自動再起動なし、初回手動seed/provisioning・既存資源自動削除なしで進めるか。④EC readiness連携・WAL/TLS/秘密rotation/復元の実証と個別承認を運用開始条件にするか。既存の合意済み業務ルールは再決定不要。本書の承認前には運用adapter依存追加、Compose/DB設定・実role/秘密・volume/ネットワーク変更を行わない。
