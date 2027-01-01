# #53 heartbeat writer SQL候補の隔離検証（運用未有効）

[PO確認済み統合Demo設計 #384](../../../../../../docs/PRODUCT_REPLICA_DEMO_OPERATION.md)では商品側専用writerが5秒ごとに時刻と単調watermarkを更新し、EC側は10秒超警報・60秒超販売停止、同期不良/欠損時は即時拒否する。V5の既存 `stream VARCHAR(64) PK, watermark BIGINT NOT NULL, published_at TIMESTAMPTZ NOT NULL` は変えない。以下はwriterのSQL/権限の実装候補を試験するもので、未決の具体方式を承認済みとは扱わない。

`advance.sql` はPREPAREによるパラメータ付きの単一UPDATE候補。DB側の同一statement時刻を使い、watermarkは行ロック下で1だけ増分する。未初期化/削除されたstreamの自動INSERT・リセットはしない。保存watermarkが負/上限、保存時刻が今回のstatement時刻より未来、stream不一致なら更新なし。運用writerは返された行数が厳密に1の場合だけ成功とし、0行・SQL異常・commit不明を成功扱いせず運用警報/失敗閉塞に接続する予定。複数writerで古い時刻のstatementが後からロックを取得しても時刻を逆行させない。statement時刻はロック待ち開始前に決まるため長時間待機は値を新しく見せかけない。運用時のlock/statement timeoutと時計の前進・逆行の監視は別途決める。時刻が等しくてもwatermark増分を許す方式は候補である。

将来の実装単位は商品appとは別の専用writer/接続、5秒周期のjob、既存V5を対象としたパラメータ付き更新（秘密・role・job設定は別承認）。固定stream識別値、初期値、手動初期化、時刻基準・同時実行、DB復元での旧watermark検出/再同期、具体ACLは未確定。列権限はstream行単位のアクセス制限ではなく、固定streamの選択は専用writer側の検証と運用境界で保証する案とする。古いバックアップの有効な行が復元される場合の世代連続性は単一UPDATEから判別できず、運用回復設計とEC側の失敗閉塞が別途必要。試験は任意の合成stream/初期値のみで実運用値を決めない。

## 実PG17隔離検証

信頼済みの固定版PG17バイナリ（#205）で、新規使い捨てクラスタだけを起動する。既存[#371系runner](../../../../../ec/src/test/resources/replica-partial/README.md)のfixture基盤（ランダム資格情報、loopback非5432、process/data identity、cleanup）を再利用し、商品側の実V1〜V5を適用する。購読や業務サービスは起動しない。

```bash
python3 services/product-master/src/test/resources/replica-heartbeat/verify.py /path/to/postgresql/17/bin
```

合成writerの列SELECT/UPDATEのみを試験用に付与し、実運用ACLには触れない。通常増分、stream欠損/違い、負値、BIGINT上限直前と上限、未来の保存時刻、実競合によるロック待ちと増分、クラスタ再起動後の継続、削除行を再生成しないこと、INSERT/DELETE/stream変更/他表アクセス拒否・UPDATE剥奪時の拒否を実PGで検証する。5秒スケジューラ・ECの10/60秒判定・運用秘密・設定・ACL・実DBの提供はこの証跡の範囲外。
