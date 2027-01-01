# #53 公開7表の実論理レプリケーション隔離検証（試験専用）

#116/#359 のカタログ契約と商品基盤の実V1〜V6を使う。LinuxのPostgreSQL17バイナリ（initdb、pg_ctl、postgres、psql）、Python3を用意して、クリーンなcheckoutで次を実行する。

```bash
python3 services/ec/src/test/resources/replica-partial/run.py /path/to/postgresql/17/bin
```

外部DB接続先や実資格情報は受け付けない。新規tempクラスタ、loopback専用非5432ポート、専用合成資格情報とfixture markerを生成する。PID・実行バイナリ・data_directoryを確認してから使う。sourceとsubscriberは同じ新規クラスタ内の別DB。sourceでは既存init.sql・V1〜V6を直接実行し、V3〜V6 owner guardのため所有者fixtureとしてFlyway履歴表だけを作る（実Flyway実行ではない）。購読側は独立した[購読DDL候補](../../../../replica-migrations/README.md)を専用所有者で実行し、#359のtest-only verifierで照合する。新規fixtureのDB所有者と購読表所有者を初めから分け、期待値・非owner・過剰ACL・再実行の拒否とrollbackも検査する。

sourceの承認済み公開7表のみ、列を明示したpublicationを作り、logical slotを先に作成してから `create_slot=false` のsubscriptionを開始する。初期copy、INSERT/UPDATE/DELETE（試験データのみ）、停止・再開・追いつき、クラスタ再起動後の継続同期、private3表不在・replicatorの公開7表SELECTのみ及びprivate読取拒否・EC runtimeのsource接続拒否とsubscriber書込拒否を検証する。すべて合成値であり、本番ロール/ACL/設定の決定ではない。

tax_ratesとreplication_heartbeatsは現在mainの実V4/V5を使用し、他5表と同様に初期copy・I/U/D・停止復旧を照合する。heartbeatのstream・watermark・時刻更新は任意の合成試験値のみ（運用job、周期、生成方式、鮮度閾値ではない）。replication_heartbeatsは既定でsource app/cleanup権限なし、試験専用replicatorに必要なSELECTのみ付与して検査する。運用DDL・実資格情報・運用権限、AWS/RDS、既存DB/role/volume/ネットワーク、CI/POM/台帳は対象外。この実試験だけで#53の完了とはしない。互換性のため旧ディレクトリ名 replica-partial は維持する。

## 鮮度・初期同期の失敗閉塞（試験専用）

同じ隔離クラスタで、購読IDに紐づく承認済み7表すべての `pg_subscription_rel` がready、購読が有効、合成heartbeatが存在して試験時刻・試験閾値の範囲内、要求した合成ID/版が揃う場合だけ試験のready判定が成立することを確認する。購読なし、6表のみ登録（値が揃っていても）、購読停止、未同期版、heartbeat欠損、試験閾値超過を拒否し、復旧後に再び成立することを実PGで検査する。時刻・閾値・stream・要求版はfixture内の合成入力であり、本番の監視、鮮度閾値、heartbeat周期・生成、版選択の実装契約ではない。試験管理者がカタログを参照するが、EC runtimeへの権限追加や実業務API・注文受付への接続は行わない。

## 非superuserの購読運用権限（試験専用）

同じ使い捨てDBはfixture管理者が所有し、購読表所有者をDB所有者から分離する。別の合成購読運用roleに `pg_create_subscription`、購読DBのCREATE、購読schemaのUSAGE、表所有者に対するSET ROLEのみを付与する（表所有者roleのINHERIT/ADMINなし、購読運用roleに直接SELECTなし）。実subscriptionは `run_as_owner=false` でその運用roleが作成・停止・再開・refresh・削除する。必須のCREATE権限/roleがない場合の作成拒否とSET ROLE拒否、実apply中のSET ROLE剥奪による更新停止・エラー増加、復付与後の追いつきを確認する。通常EC runtimeと購読運用roleのsource接続拒否、runtimeの非秘密catalog状態読取、両者の接続文字列読取拒否を確認する。sourceの専用replicatorと購読運用roleは別であり、既存公開7表以外への付与はしない。これらはPG17の動作検証であり、実運用roleの採用・秘密配送・既存DB権限変更を決定するものではない。

終了時は試験専用subscriptionとslotを外し、新規クラスタだけ停止・破棄する。所有情報が一致しない場合は削除せず失敗する。通常DBや既存クラスタの接続先を指定しない。

## #182／#53 公開業務文字列のCc境界

実V6を単一TXで適用し、最後に商品app roleから承認済み11列へ非NUL Cc64種×3位置（2112件）のUPDATEを試行する。対象CHECKによる拒否と両DBのsnapshot不変を確認する。許容Unicode（空白・Cf・NFC/NFD相当の文字列・全半角・補助文字）2パターンを全11列に更新し、EC runtimeで読み取ったUTF-8 bytesがsourceおよび入力と完全一致することを確認する。購読側の業務CHECK追加やデータ補正は行わない。
