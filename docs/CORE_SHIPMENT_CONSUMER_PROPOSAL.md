# #110 UC01 内部受信候補（未接続）

- #497 Shipment ApplicationService と #506 POM候補の通常統合上に追加。既存2ブランチ・POM・ERD・例外台帳は変更なし。この候補は依存承認前にPR/mergeしない。
- ECの現行 Kafka publisher は key=orderId文字列、value=固定JSON、ヘッダなし。承認済みtopicは retail.ec.order-events.v1。replayAttemptの表現は後続復旧設計に残されているため、ヘッダは業務・順序・認可・payload hashの根拠にせず、イベント種別等をヘッダから上書きしない。将来のlistenerは信頼済みbroker/ACL、限定groupとByteArrayDeserializerを必須とする。
- 正本 schema は docs/events/order-event.v1.schema.json。サービス単体コンテナにも同じバイトを配布するためclasspath resourceを置き、実正本とのバイト一致をテストで必須にする（POM不変）。Networknt 3.0.9 はremote redirectの既知制約問題があるため、固定Classpath SchemaLocationだけをロードし、fetchRemoteResources(false) と非classpath blockを設定。外部schema URL・payload由来schema選択不可。
- Jakarta Domainに入る前に標準UTF8 decoder（不正バイト拒否）、Jackson strict duplicate/trailing tokens、JSON Schemaのformat assertions、正本UUIDの往復完全一致・Kafka key一致、数値はintegral node・long範囲を検証。Jackson例外は値を記録せず安全な不正扱い。元wire value bytesそのままSHA-256を保持し、再送の空白変更も別証跡。
- UC01のみ、他種別は拒否。ApplicationServiceへの内部呼出まで。listener/ack/DLT/実原価M2M/ID生成adapter/UC11-12の先行受信実装は未接続なので実配信・計上不可。Header単独の自己申告は送信元認証ではない。
- 承認済みCORE_SALES_EVENTS §3は「イベント受口はInfrastructure ... ApplicationServiceを呼ぶ」と明記する一方、Harness layered.direction は起点Infra→Applicationの直接依存を3件検出した。配置設計との整合をPL判断に委ね、規約回避や例外台帳変更はしない。
