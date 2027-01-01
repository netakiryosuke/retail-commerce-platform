# #53 公開5表の実論理レプリケーション隔離検証（試験専用）

#116/#359 のカタログ契約と商品基盤の実V1〜V3だけを使う。LinuxのPostgreSQL17バイナリ（initdb、pg_ctl、postgres、psql）、Python3を用意して、クリーンなcheckoutで次を実行する。

```bash
python3 services/ec/src/test/resources/replica-partial/run.py /path/to/postgresql/17/bin
```

外部DB接続先や実資格情報は受け付けない。新規tempクラスタ、loopback専用非5432ポート、専用合成資格情報とfixture markerを生成する。PID・実行バイナリ・data_directoryを確認してから使う。sourceとsubscriberは同じ新規クラスタ内の別DB。sourceでは既存init.sql・V1/V2/V3を直接実行し、V3 owner guardのため所有者fixtureとしてFlyway履歴表だけを作る（実Flyway実行ではない）。購読側は#359のtest-only schema/verifierを使用する。

sourceの実装済み5表のみ、列を明示したpublicationを作り、logical slotを先に作成してから `create_slot=false` のsubscriptionを開始する。初期copy、INSERT/UPDATE/DELETE（試験データのみ）、停止・再開・追いつき、クラスタ再起動後の継続同期、private3表不在・replicatorのprivate読取拒否・EC runtimeのsource接続拒否とsubscriber書込拒否を検証する。すべて合成値であり、本番ロール/ACL/設定の決定ではない。

tax_ratesとreplication_heartbeatsはsource未実装としてPENDING、subscriberの空表を確認する。V4候補を転写しない。実7表publication/運用DDL、heartbeat更新や鮮度閾値、AWS/RDS、既存DB/role/volume/ネットワーク、CI/POM/台帳は対象外。この実試験だけで#53の完了とはしない。

終了時は試験専用subscriptionとslotを外し、新規クラスタだけ停止・破棄する。所有情報が一致しない場合は削除せず失敗する。通常DBや既存クラスタの接続先を指定しない。
