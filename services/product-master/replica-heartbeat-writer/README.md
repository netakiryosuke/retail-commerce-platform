# #53 heartbeat writer（実運用未接続）

[PO確認済みの運用設計](../../../docs/PRODUCT_REPLICA_DEMO_OPERATION.md)（#384）と[具体方式提案](https://github.com/netakiryosuke/retail-commerce-platform/issues/53#issuecomment-8287343135)・[PO承認](https://github.com/netakiryosuke/retail-commerce-platform/issues/53#issuecomment-8287375489)（2027-01-01 18:00:13 UTC）に基づく。商品appのSpring起動・Flyway・Composeから独立した専用writerの候補であり、このディレクトリ単独ではDB接続もループ起動も行わない。

- 初回構築時に固定stream `product_master_public_v1` の行を初期watermark=1で用意する。これは明示的なprovisioningの別スライスであり、writerにINSERTや再初期化を許可しない。
- `advance.sql` は固定streamをバインドして既存行だけを1文で更新する。DBの文開始時刻とwatermark+1を使用し、同時更新は行ロックと条件再評価で単調性を保つ。欠損、負値、BIGINT上限、保存時刻が今回の文開始時刻より未来なら更新なし。時刻一致でもwatermark増分を許す。
- `heartbeat_writer.advance` は将来の専用接続adapterが提供するtransaction context内で、SQLが返した行数が1の場合だけcommitする。0行/想定外件数・SQL異常・commit不明は失敗となる。adapterは未commit時または異常時にrollback/closeし、例外を握り潰さず、指定SQLとバインド値を変更しないこと。接続先の独立確認、実role/資格情報・秘密配送、接続/transaction timeoutは運用統合時に別途レビューする。
- `heartbeat_writer.run` は明示的に呼び出された場合のみ、最初に1回更新し、単調時計を使って5秒の開始間隔で非並列の更新を行う。処理超過時は過ぎた開始時刻を飛ばし、短い間隔で取り戻さない。停止要求後は次を開始せず、更新失敗は例外として抜ける（自動retry/再初期化なし）。この候補はjob起動/監視/運用再起動を登録しない。
- DB復元後の世代確認と実運用role/ACLは別途承認・検証する。単一UPDATEだけでは旧バックアップの有効な小さいwatermarkへの復元を検出できない。列権限は行境界ではなく、EC側の10/60秒・必要版による失敗閉塞と運用回復手順は別スライス。

## 試験

実資格情報、既存DB、既存クラスタの接続先を使用しない。単体試験は擬似transactionと擬似単調時計、実PG試験は固定版#205で使い捨てクラスタ内の実V1〜V5を適用し、同じ `advance.sql` をPREPAREで実行する。実運用adapterのcommit/rollback・接続・監視・5秒jobの起動は未有効であり実証済みとはしない。

```bash
python3 -m unittest discover -s services/product-master/src/test/resources/replica-heartbeat -p 'test_*.py' -v
python3 services/product-master/src/test/resources/replica-heartbeat/verify.py /path/to/postgresql/17/bin
```

`heartbeat_transaction.transaction` は、同一接続/transactionで接続先・role・deployment ID等を確認済みの専用RawCursor接続を返す関数を注入する前段adapter。固定SQLとstreamのみ、最大2行を取得してcoreで1行を判定、commit成功後のみ確定、異常・未commit時のrollback/close、固定エラーを合成mockで検証する。実接続関数、Psycopg依存、設定/秘密fileの読取り、TLS/接続先確認・timeout・監督プロセスの実装は含まない。この関数だけで接続先の正当性が保証されたとは扱わず、実接続およびwriterの起動は接続契約を満たす後続実装まで行わない。

`heartbeat_password_file.read_password_file(Path)` は[#53のPO承認](https://github.com/netakiryosuke/retail-commerce-platform/issues/53#issuecomment-8308456453)に基づく接続factory用の独立した読取り部品。Linuxの絶対パス・非root実効UID所有の通常ファイル・mode 0400・単一linkのみを許可し、親を含めsymlinkを辿らず、open前後・読取り後のdescriptorと名前の同一性およびmetadataを照合する。空、不正UTF-8、改行/制御文字を拒否し、その他の値はstrip/変換せず返す。例外は固定内容のみ。上記unittestを非root UIDで実行し、合成一時ファイルで検証する。これは秘密供給元と実行環境を信頼する前提の読取り境界であり、配備時のread-only mount、専用UIDの分離、信頼済みディレクトリの管理、停止中の管理者による原子的rotation、接続時の秘密非出力は後続で検証する。接続・DDL・購読設定・監視/起動は行わない。
