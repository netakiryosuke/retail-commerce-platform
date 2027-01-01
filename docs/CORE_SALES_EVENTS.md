# 基幹売上計上・レポート・イベント連携 詳細設計

[Issue #19](https://github.com/netakiryosuke/retail-commerce-platform/issues/19) のPO・PL合意。#14〜#18と既存ARCHITECTURE/BUSINESS_FLOWを前提とする。管理会計相当のデモであり、仕入・棚卸評価・総勘定元帳・実税務申告を実装しない。API・ERD・ユースケース・ApplicationService・イベント定義は実装前レビュー対象。

## 1. 責務・業務原則

| 基盤 | 責務 |
|---|---|
| EC | 元注文/明細・売上/返品確定・値引/税/カード請求/返金・出荷とOutboxの正本 |
| 商品マスタ | SKU/共通分類・非公開の有効期間付きマスタ原価、基幹専用参照API |
| 基幹core-service | 売上伝票・返品赤伝・原価版固定、冪等計上、管理集計 |
| ポイント | 同じ出荷/返品イベントを別consumer groupで処理。予約消費/付与/返還/取消の独立台帳 |
| Kafka | 非同期配送、Consumer障害分離、復旧・DLT |
| core-admin BFF | 専用スタッフRealm client、売上閲覧/原価粗利閲覧/連携運用権限を分離 |

売上は出荷確定時の事実（PSP capture成功または請求0）で計上。オーソリ/注文受付のみは売上にしない。返品は#18の金融確定で元売上伝票を変更せず、元注文/明細を参照する独立返品伝票（赤伝）にマイナス数量・金額を計上。業務日付はECの確定時刻をJST日付に変換し、基幹処理/受信時刻と分ける。遅延到来も元業務日に反映、レポートに集計時刻と連携異常時の注意を示す。PSP capture・実入金・基幹売上計上は別物。

## 2. 原価と管理集計

実際の売上原価は仕入・棚卸評価（先入先出、平均、小売の売価還元法等）、商品マスタの現行原価と必ずしも等しくない（[企業会計基準](https://www.asb-j.jp/jp/accounting_standards_system/details.html?topics_id=24)）。デモではSKUの有効期間付き商品マスタ設定原価を用いた **マスタ原価による想定粗利**。税抜額で計算。ECへ原価を公開/複製しない。基幹Consumerが用途限定M2M APIにSKU・出荷業務時刻を渡し当時の原価版/単価を取得、売上明細に固定。過去版の破壊更新・有効期間の重複禁止。欠損/障害時は0や現行値で代用せず計上保留・再試行/DLT。返品は元取引の固定原価。過去売上/原価を上書きしない。実仕入・在庫評価・原価訂正の会計調整は対象外。

| 指標 | 基準 |
|---|---|
| 値引前商品額 / ポイント値引額 | 元取引の税込/税抜・値引配賦、返品は元配賦を赤計上 |
| 商品売上・返品・純売上 | 値引後税抜商品額、返品はマイナス、純商品売上は合計 |
| 送料・税額 | 送料は別区分、税率別元確定税額、返金は元配賦を赤計上 |
| カード支払/返金 | 元capture/返金確定額、PSP実入金ではない |
| 想定商品原価/粗利 | 固定原価×数量、返品は元原価赤計上、想定粗利=純商品売上−純想定原価 |
| 再販不可返品損失 | 再販不可数量×元原価を別損失指標。損失考慮後の想定利益=想定粗利−この損失 |

例（税抜・送料除外）：売上1,000円、原価600円、粗利400円。再販可返品は売上−1,000/原価−600、通算純売上・粗利0。再販不可は同じ赤伝＋損失600、損失考慮後−600。実廃棄・返金手数料等の会計科目/財務仕訳とは区別。送料を商品別利益に重複加算せず、商品集計と別区分で総額整合。

共通分類/SKU名・IDを出荷時snapshotに固定、返品は元分類。カテゴリ/SKU別集計は共通分類を用い、複数EC販促カテゴリで二重計上しない（代表共通分類1つ、なければ未分類）。分類・名称改定後の過去取引再分類は初期対象外。

## 3. ユースケース図・ApplicationService

```mermaid
flowchart LR
  E["EC Producer"]
  B["売上閲覧スタッフ"]
  G["原価閲覧スタッフ"]
  O["連携運用担当"]
  P["商品マスタ原価API"]
  subgraph CORE["基幹売上基盤"]
    subgraph SA["売上サービス / SalesApplicationService"]
      U11(["UC11 注文成立受信記録"])
      U12(["UC12 注文取消受信記録"])
      U01(["UC01 出荷売上計上"])
      U02(["UC02 返品赤伝計上"])
      U03(["UC03 売上集計レポート照会"])
      U04(["UC04 売上/返品伝票検索"])
      U05(["UC05 売上/返品伝票照会"])
      U06(["UC06 想定原価・粗利・損失レポート照会"])
    end
    subgraph IA["イベント復旧サービス / IntegrationRecoveryApplicationService"]
      U07(["UC07 連携失敗検索"])
      U08(["UC08 連携失敗照会"])
      U09(["UC09 手動再投入"])
      U10(["UC10 再投入結果照会"])
    end
  end
  E --> U11 & U12 & U01 & U02
  U01 --> P
  B --> U03 & U04 & U05
  G --> U06
  O --> U07 & U08 & U09 & U10
```

| UC | ApplicationServiceとメソッド署名案 | 責務 |
|---|---|---|
| 11 | SalesApplicationService / void recordOrderEvent(OrderAcceptedEvent orderAcceptedEvent) | 売上未計上、注文sequence開始・業務キーの受信記録のみ、冪等 |
| 12 | 同上 / void recordOrderEvent(OrderCancelledEvent orderCancelledEvent) | 売上未計上、注文成立後の取消を順序付き受信記録、冪等 |
| 01 | 同上 / void postShipment(ShipmentEvent shipmentEvent) | イベント検証、同一業務キー、確定値と取得原価版のDomain台帳、冪等 |
| 02 | 同上 / void postReturn(ReturnEvent returnEvent) | イベント検証、同一業務キー、元明細・元原価/数量の返品台帳、冪等 |
| 03 | 同上 / Page<SalesSummary> summarize(LocalDate businessDateFrom, LocalDate businessDateTo, SalesGrouping salesGrouping, Optional<SkuId> skuId, Optional<CategoryId> commonCategoryId, Pageable pageable) | 売上/返品台帳のDomain集計・業務日、通常売上閲覧、原価非開示 |
| 04 | 同上 / Page<SalesDocument> searchDocuments(LocalDate businessDateFrom, LocalDate businessDateTo, Optional<OrderId> ecOrderId, Optional<DocumentKind> documentKind, Pageable pageable) | 売上/返品伝票検索、通常売上閲覧、原価非開示 |
| 05 | 同上 / SalesDocument lookupDocument(DocumentId salesDocumentId) | 単一伝票と元伝票参照の照会、原価非開示 |
| 06 | 同上 / Page<MarginSummary> summarizeMargins(LocalDate businessDateFrom, LocalDate businessDateTo, SalesGrouping salesGrouping, Optional<SkuId> skuId, Optional<CategoryId> commonCategoryId, Pageable pageable) | 原価/粗利専用権限、元版/返品損失、想定粗利 |
| 07 | IntegrationRecoveryApplicationService / Page<FailedEvent> search(Optional<ConsumerGroup> consumerGroup, Optional<FailureStatus> failureStatus, Optional<Instant> failedFrom, Optional<Instant> failedTo, Pageable pageable) | 有限retry後の連携失敗検索、全検索条件は任意。group未指定でもSecurityContextで許可されたgroupのみ、最小メタデータ |
| 08 | 同上 / FailedEvent lookup(FailureId failureId) | 単一失敗の原因/状態照会、許可group |
| 09 | 同上 / EventReplay retry(FailureId failureId, ReplayReasonCode reasonCode, IdempotencyKey idempotencyKey) | 明示手動再投入、監査、不変payload・元キー |
| 10 | 同上 / EventReplay lookupReplay(ReplayId replayId) | 再投入・計上確認の結果状態照会 |

HTTP名（from/to/groupBy/kind/categoryId等）とApplicationServiceの引数名はControllerで対応付ける。ReplayReasonCodeはHTTP reasonCodeの1〜64字を持つDomain値であり、HTTP型・項目名を変更しない。

### UC04〜05 売上・返品伝票のHTTP表現（#250・PO確認待ち）

通常売上権限 `core-api` / `sales.read` の伝票検索・照会について、承認済みDomain業務属性の対応を次のように整理する提案。未実装の従来HTTP `lineId` は「元明細ID」と記載されていたが、基幹自身の明細IDへの意味補正をPO確認事項とし、EC元明細IDと基幹明細IDを別項目で明示する。承認前にPresentation実装を確定しない。

| HTTP属性 | SALE | RETURN |
| --- | --- | --- |
| `lineId` | `SaleLine.id`（基幹自身） | `ReturnLine.id`（基幹自身） |
| `sourceLineId` | `SaleLine.sourceLineId`（EC元売上明細） | null |
| `originalLineId` | null | `ReturnLine.originalLineId`（EC元返品対象明細） |
| `saleLineId` | null | `ReturnLine.saleLineId`（基幹元売上明細） |
| `sourceId` | `SaleDocument.sourceShipmentId` | `ReturnDocument.sourceReturnId` |
| `originalDocumentId` | null | `ReturnDocument.saleDocumentId` |
| `originalShipmentId` | null（出荷IDはsourceId） | `ReturnDocument.originalShipmentId` |
| `earnedPoints` | `SaleLine.earnedPoints` | null |
| `earnedPointsRevoked` | null | `ReturnLine.earnedPointsRevoked` |
| `resellableQuantity` | null | `ReturnLine.resellableQuantity` |

全項目は必須、上表で非該当の種別のみnull。IDは正本UUID、小文字36字（基幹自身の新規単独PKはUUIDv7）。付与・取消・再販数量の該当値は0〜9007199254740991の整数、取消数は正符号（0含む）、再販可能数量は0〜返品絶対数量、送料の該当値は0。RETURNの数量・金額は赤伝符号のまま返す。`pointDiscountAmount` はSALEでは `SaleLine.amounts.discountAmount == usedPoints`、RETURNでは `ReturnLine.signedAmounts.discountAmount == -usedPointsReturned`（1pt=1円）に対応するため、使用数/返還数そのものは重複追加せず既存名称・符号を維持する。付与・取消の伝票合計は明細から導出可能。商品名・分類・税率は固定した元売上スナップショットに従い、返品で当日値へ置換しない。

原価版・単価・原価金額・返品損失・粗利、及び顧客PIIは通常伝票のHTTPレスポンスから除外し、既存の `sales.margin.read` 専用の原価レポートを維持する。金額/原価を含むDomainを直接無制限serializeせず、Presentationの許可項目表現で秘匿境界を守る（BFFのみの隠蔽に依存しない）。UC署名・Repository・TX・認可範囲・ERD・イベント・リクエスト・レポートAPIは変更しない。

基幹のUCと公開業務メソッドを利用目的ごとに一対一（12件）とする。UC01から呼ぶ商品マスタ原価参照は外部基盤のUC（商品マスタ SkuCostApplicationService / List<SkuCost> lookupEffectiveCosts(List<SkuId> skuIds, Instant shipmentOccurredAt)）であり、基幹自身のUCとして重複計上しない。基幹側Application Port CostLookupPortで抽象化し#116と整合する。

SalesApplicationServiceは売上Domain単位に凝集し、CRUD/レポートを理由に別のQuery Serviceを立てない。集計はDomainのSalesSummary/MarginSummaryを扱い、RepositoryのSQL集計結果もDomain値へ変換する。Controllerは業務リソースのHTTP表現を作成し、通常の表示整形はBFF。ApplicationServiceのMethod Security（@PreAuthorize）で従業員・機械の用途/対象・scopeを照合し、主体はSecurityContextから取得。イベント受口はInfrastructure、Kafka topic/group/schemaを検証の上ApplicationServiceを呼ぶ（外部HTTP計上APIを持たない）。原価API通信はDB TX外、台帳・受信冪等記録は同一TX。原価照会やraw DLTは経路別の許可権限、ECや通常売上スタッフに原価を公開しない。

## 4. 基幹DB ERD（設計案）

```mermaid
erDiagram
  sale_documents ||--|{ sale_lines : includes
  sale_documents ||--o{ return_documents : original
  return_documents ||--|{ return_lines : includes
  sale_lines ||--o{ return_lines : original
  order_event_progresses ||--o{ inbound_events : tracks
  inbound_events o|--o| sale_documents : confirms
  inbound_events o|--o| return_documents : confirms
  sale_documents {
    uuid id PK
    uuid order_id UK
    uuid source_shipment_id UK
    uuid event_id UK
    date business_date
    timestamptz occurred_at
    timestamptz posted_at
    bigint gross_amount
    bigint discount_amount
    bigint net_amount
    bigint tax_amount
    bigint card_amount
  }
  sale_lines {
    uuid id PK
    uuid sale_document_id FK
    uuid source_line_id
    varchar(8) line_type
    uuid sku_id
    uuid common_category_id
    varchar(200) category_name
    varchar(200) sku_name
    bigint quantity
    bigint gross_amount
    bigint discount_amount
    bigint net_amount
    bigint tax_amount
    bigint charge_amount
    bigint used_points
    bigint earned_points
    int tax_rate_basis_points
    bigint unit_cost
    uuid cost_version_id
    bigint cost_version
  }
  return_documents {
    uuid id PK
    uuid sale_document_id FK
    uuid source_return_id UK
    uuid event_id UK
    date business_date
    timestamptz occurred_at
    timestamptz posted_at
    bigint gross_amount
    bigint discount_amount
    bigint net_amount
    bigint tax_amount
    bigint card_amount
  }
  return_lines {
    uuid id PK
    uuid return_document_id FK
    uuid sale_line_id FK
    bigint signed_quantity
    bigint resellable_quantity
    bigint signed_gross_amount
    bigint signed_discount_amount
    bigint signed_charge_amount
    bigint signed_net_amount
    bigint signed_tax_amount
    bigint signed_cost_amount
    bigint used_points_returned
    bigint earned_points_revoked
    bigint return_loss
  }
  order_event_progresses {
    uuid order_id PK
    bigint last_sequence
    varchar(9) state
    timestamptz updated_at
  }
  inbound_events {
    uuid event_id PK
    uuid order_id FK
    bigint order_sequence
    varchar(200) business_key UK
    bytea payload_hash
    varchar(14) event_type
    timestamptz processed_at
  }
  replay_audits {
    uuid id PK
    uuid source_event_id
    varchar(15) consumer_group
    varchar(100) original_topic
    int original_partition
    bigint original_offset
    varchar(512) actor_ref
    varchar(64) reason_code
    bytea idempotency_key_hash UK
    varchar(128) failure_id
    varchar(9) state
    timestamptz occurred_at
    timestamptz updated_at
    varchar(64) result
  }
```

inbound_eventsは正常処理済みイベントのみ（売上を計上しないOrderAccepted/OrderCancelledの受信記録も含む）。DLT未解決は成功記録に入れない。UNIQUE(order_id,order_sequence)、sequence>=1、order_idはorder_event_progressesへのFK。注文進捗行を作成・ロックし、last_sequence（初期0）+1のみを新規適用する。成功済みの同一eventId/業務キー/sequence・同一内容の再送はno-op、欠番は保留、同sequenceで別内容は不整合として隔離。状態INITIAL/ACCEPTED/CANCELLED/SHIPPEDを保持、成立→取消または出荷、出荷後は返品（SHIPPEDのまま）。異なる業務キーによる二重出荷・取消後出荷・出荷前返品は拒否。order_event_progressesの更新とinbound_events・必要な売上/返品伝票作成は同一TX。replay_auditsは元event未処理でも作成するためsource_event_idの物理FKなし、リカバリキー一意。売上伝票のorder ID・source_shipment_id（出荷イベントshipmentId、NOT NULL）・event ID各一意。売上伝票API sourceIdはsource_shipment_idを返す。返品のoriginalShipmentIdは永続化済み元出荷IDと注文ID・元行が一致することを検証し、不一致を孤立返品として隔離する。return伝票のsourceIdはsource_return_id。sale lineのUNIQUE(sale_document_id,source_line_id)、return IDとevent ID各一意。返品行は元sale lineと元明細数量内の単位・業務キー一意、元売上行ロックの下で累積返品絶対数量・金額/税/原価が上限以内。符号・再販数量<=返品絶対数・返品損失>=0・値引上限等CHECK。送料行はSKU/分類・原価版Nullable、原価0、別line_type。商品は分類/名前/ID/数量/原価版必須（未分類値は明示）。INDEX(business_date)、SKU/分類/税率、元伝票/元明細参照・複合業務キー、期間集計の必要索引。業務外部識別子は他DB FKなし。売上/赤伝の元値は不変、台帳・受信記録の同一TX、先行待ちを成功扱いしない。顧客PIIを不要に保存しない。


### 4.1 物理列の型・制約（#146レビュー候補）

物理表名は上図の複数形snake_caseの7表、Domainクラスは単数形（SaleDocument等）。全FK・索引・Mapper・SQLで同名を使用する。UUIDは基幹生成の各伝票/明細/再投入IDおよび注文・出荷・返品・明細・SKU/共通分類・eventIdの正本参照に使用する。新規単独PKは原則v7、既存参照IDは再発行しない。外部基盤IDに他DBへの物理FKを設けない。

| 列（表） | 型・制約の根拠 |
|---|---|
| order_id（sale_documents/order_event_progresses/inbound_events）、source_shipment_id、source_return_id、source_line_id | uuid、NOT NULL。Kafka/HTTPの小文字ハイフン付き標準36字を境界で検証して型付き正本参照を保持。参照列も同一型。 |
| business_key | VARCHAR(200)、1〜200 Unicodeコードポイント、NOT NULL。不透明な既存値として完全一致で保持。 |
| sku_id、common_category_id（sale_lines） | uuid、PRODUCTは必須、SHIPPINGはNULL。商品マスタの正本ID、未分類はマスタ上の明示分類UUID。 |
| sku_name、category_name（sale_lines） | VARCHAR(200)、1〜200、PRODUCTは必須、SHIPPINGはNULL。 |
| cost_version_id、cost_version、unit_cost（sale_lines） | 商品原価APIのSkuCost.id=UUID、version=int64非負、unitCostYen=0〜9,007,199,254,740,991の整数（同範囲のCHECK）を同じ出荷時点の版として固定。従来のtext cost_versionは型付きIDと版番号に分解。PRODUCTは3値必須、SHIPPINGは版ID/番号NULLかつ原価0。原価版名の文字列を合成しない。 |
| line_type、event_type | VARCHAR(8) / VARCHAR(14)、NOT NULL、CHECKによりPRODUCT/SHIPPING、OrderAccepted/OrderCancelled/OrderShipped/ReturnRefundedの各既存列挙値のみ。 |
| state（order_event_progresses / replay_audits） | 各VARCHAR(9)、NOT NULL、CHECKは前者INITIAL/ACCEPTED/CANCELLED/SHIPPED、後者ACCEPTED/PUBLISHED/CONFIRMED/FAILED。 |
| consumer_group、original_topic（replay_audits） | VARCHAR(15) / VARCHAR(100)、NOT NULL。前者はcore-sales-v1/point-ledger-v1の既存許可リストCHECK、後者はHTTP既存1〜100字、元Topicの許可リストを照合。partitionはKafkaの非負int、offsetは非負bigint。 |
| failure_id、reason_code、result（replay_audits） | VARCHAR(128) / VARCHAR(64) / VARCHAR(64)。既存HTTPの1〜128、1〜64、1〜64（resultは未確定時NULL、HTTP resultCodeは省略）。理由・結果は安全な分類コードのみ、自由記述/raw payload/例外メッセージを保存しない。 |
| actor_ref（replay_audits） | VARCHAR(512)、NOT NULL、1〜512字を内部監査参照の設計上限候補とする。SecurityContextから導出する安定した認証済み主体の不透明参照（issuerとsubjectの衝突を防止）、表示名・メール・生tokenは保存しない。認証基盤と参照の生成/上限を契約化してから実装し、切捨て・任意入力による主体偽装は禁止。 |
| payload_hash、idempotency_key_hash | bytea NOT NULL CHECK(octet_length(列)=32)。SHA-256の固定32byteをDBに保存（表示用16進表現とは別）。payloadの同一性判定は既存eventId/businessKey/sequence照合と合わせる。再投入は元topic/key/payload不変。キーはHTTP Idempotency-Keyの16〜128字を検証し、既存の主体/操作スコープを含む衝突しない符号化でハッシュ化、生キー非保存。同一キー別入力は既存409。ハッシュ入力の決定的な符号化を実装前にテストfixtureで固定し、再送時の符号化変更を禁止する。 |
| source_event_id（replay_audits） | UUID。正常な元eventIdのみ保持し、イベントIDが解釈不能なDLTを扱う場合はNULL（HTTP FailedEvent.eventIdもnull可）。架空IDを生成しない。既存failureId/group/topic/partition/offsetによる監査・重複防止は維持し、これだけを理由に再投入を許可しない。 |

受信時のearnRuleVersion（1〜200字）はポイント側の付与契約であり、基幹の売上計上に使わず、この7表に列を追加しない。memberId/checkoutIdの正本UUID表記、correlationId/cancellationIdの既存不透明文字列境界も受信検証するが、基幹台帳に不要な値を保存しない。

DBのVARCHAR(n)はUTF-8のコードポイント数を上限とする（バイト数/Java UTF-16の長さではない）。OpenAPI/JSON SchemaのminLength/maxLengthに合わせ、Java側もコードポイント数を検証する。補助平面文字・結合文字はコードポイント単位で数え、前者を2文字扱いする単純な@Sizeは適用しない。外部不透明値にtrim/正規化/大小文字変換/数値化を行わず、決定的な照合（ID/キーに非決定的な大小文字無視照合を使用しない）。不正サロゲート・PostgreSQLで保存不可のNULは切り捨てず入力不正として隔離し、共有契約上の扱いも確認する。必須名称や内部コードの空白のみ拒否は明示検証、KafkaのminLengthだけの値に追加の拒否条件を暗黙適用しない。DBにはNOT NULL、CHECK(char_length(列)>=1)、該当する列挙/相関条件を付け、任意項目はNULLを許す。

数量（quantity/signed_quantity/resellable_quantity）はbigintとしKafka/OpenAPIの整数上限9,007,199,254,740,991と整合させる（従来intは範囲不足）。sequenceも同上、進捗初期0、受信1以上。税率bpsはint 0〜10000。金額・ポイントはbigint、既存正負・上限・元明細配賦を維持し、乗算/集計はオーバーフローを検出して不正な結果を成功扱いしない。日付はdate、瞬間はtimestamptz、JST業務日を保持。元イベント全JSONや顧客PIIをこの7表に追加しない。

### 4.2 #155 横断契約の整合（設計候補）

[注文イベント・正本識別子/数値契約](ORDER_EVENT_ID_CONTRACT.md)に従い、共有schema/fixtures、基幹OpenAPI、商品原価API、ポイント、ECを整合する。SalesDocument.orderId/sourceId、SalesLine.lineId/originalLineId、検索orderIdは正本UUID、SKU/分類のSalesGroup.keyも正規UUID（他のグループ種別は既存文字列のまま）。原価参照は正本SKUと出荷確定時刻を使用し、欠損や架空IDを成功扱いしない。正本ID以外の文字列に関する既存NUL/不正Unicodeの拒否・隔離は維持する。APIパス/業務ルール/金額型は不変。実装配信前にPOレビューを行い、既存配信/データがあれば別途移行・互換性を確定する。

集計・原価×数量、Kafka offsetの公開値は既存JSON安全整数上限Mを維持する。内部は正確な整数計算・overflow検知、範囲外の結果は[共通Problem Details契約](api/PROBLEM_DETAILS.md#numeric-range-exceeded)に従って明示失敗（422 `NUMERIC_RANGE_EXCEEDED`を設計レビュー候補とする）。元値の丸め・切捨て・部分結果・文字列化は禁止。業務端数処理は既存ルールを維持。

### 4.3 Domain検証と後続受入（#131/#132）

各Entity/Value ObjectでJakarta Bean Validation（@NotNull、適切な@Size/@Pattern/@PositiveOrZero/@Valid等）を使い、キャッシュされたValidatorFactory/ValidatorのDomainValidatorで初期化後に明示検証する。Unicodeコードポイント制約はそれに適した検証を実装する。Java recordはcompact constructorの暗黙代入前のthisを検証せず、明示canonical constructorで初期化後に検証または適切な引数検証を行う。Controllerの入力検証だけに依存せず、新規・Repository復元・状態遷移後に同じ不変条件を守る。DomainにSpringを追加しない。列挙、相関、金額/数量の符号、原価版、元明細累積上限、sequence・業務キー・同一内容の冪等/再投入競合はDomainとDB制約・既存TX/ロックで維持する。違反の例外・ログ・応答に拒否値、原価、PII、生キーを漏らさない。

実装はPOレビュー済み設計から後続 #111（台帳）、#110（受信）、#113（レポート）、#114（復旧）へ引き継ぐ。既存データがある場合は適用済みmigrationを改変せず、文字数・型・重複・FK・照合の事前検証をしてからデータ保持型の追加migrationを行う。切捨てや不正値の暗黙補正は禁止。Domain単体で正常/無効値・上限±1・補助平面/結合文字・復元/更新を、実DBで型/NOT NULL/CHECK/重複/相関・並行/再送/赤伝・範囲保持を検証し、既存イベントfixture・HTTP契約と照合する。独立レビュー・公式・CI/Harnessを通常どおり実施する。本差分は設計のみで実装・migration・実DB試験を行わない。

## 5. API定義案（基幹＋商品原価参照）

[基幹API一覧](api/core/README.md) ／ [OpenAPI](api/core.openapi.json)。閉域API、役割別prefixなし、Method Security。顧客・ECスタッフ・別Realm clientの資格を拒否。GETはqueryによる検索条件、ページ0始まり、size上限100、期間最大366日（JST業務日）、安定sort。金額は税抜/税込の意味を明示した符号付き整数円。通常売上閲覧、原価/粗利閲覧、連携運用を分離。

| 呼出元/audience | Method/path | 入出力・成功 | 認可・異常 |
|---|---|---|---|
| core M2M/product-internal | GET /sku-costs?skuId=…&effectiveAt=… | SKU ID繰返し1〜100、出荷確定時刻、page=0 size=SKU数 → 全原価版のSkuCostPage | core.cost.read専用、EC不可、欠損404/重複409/障害503。#116商品側OpenAPI |
| staff/core-api | GET /sales-reports | from,to,groupBy=DAY/MONTH/SKU/CATEGORY/TAX_RATE、skuId/categoryId任意、page,size→Page<SalesSummary>＋asOf/連携状態 | sales.read、通常売上/返品/送料/税/カード、原価や粗利なし |
| staff/core-api | GET /sales-margin-reports | 同条件→Page<MarginSummary>＋asOf/連携状態 | sales.margin.read（通常売上だけでは不可）、想定原価・粗利・返品損失 |
| staff/core-api | GET /sales-documents | from/to、orderId/kind任意、page,size→Page<SalesDocument> | sales.read、符号付売上/赤伝、原価なし |
| staff/core-api | GET /sales-documents/{documentId} | →SalesDocument/元伝票参照・明細 | sales.read、原価なし |
| operator/core-api | GET /integration-failures | group/status/from/to/page,size→Page<FailedEvent> | integration.read、許可済groupのみ、raw payload不可 |
| operator/core-api | GET /integration-failures/{failureId} | →失敗最小メタデータ | integration.read、許可group |
| operator/core-api | POST /integration-replays | failureId, reasonCode、Idempotency-Key→202 EventReplay、Location | integration.replay、MFA再確認、監査、同一key別入力/再処理競合409 |
| operator/core-api | GET /integration-replays/{replayId} | →再投入と計上確認状態 | integration.read、許可group、再投入と処理成功は別 |

基幹専用Next BFF staff Realm client/audience、個別セッションDB/鍵、MFA。原価なしのSalesReportと機微なSalesMarginReportは異なる業務リソースと認可。閲覧範囲はMethod Security、HTTP表現に通常レポートの原価字段を作らない。統合失敗は対象groupのDLTから読み取り、利用者には最小メタデータと不透明failureIdだけを返す。再投入リソースは監査DBに作成後、元Topic/キー/ペイロード不変で再投入し、応答喪失は同一replayId/操作キーで追跡。ACCEPTED/PUBLISHED/CONFIRMED/FAILEDを区別し、Kafka ackだけで計上成功とは扱わない。DLT元offset/イベントID・groupの一意性、同じ元失敗の並行replay禁止。PIIや原価値を生ログに載せない。

## 6. Kafkaトピック定義（候補）

| Topic | Producer / consumer groups | key・用途 |
|---|---|---|
| retail.ec.order-events.v1 | EC Outbox / core-sales-v1, point-ledger-v1 | orderId。OrderAccepted, OrderCancelled, OrderShipped, ReturnRefunded |
| retail.core.order-events.dlt.v1 | core consumer | orderId、元payload/headers、元topic/partition/offsetと失敗分類 |
| retail.point.order-events.dlt.v1 | point consumer | 同上。基幹失敗とは別 |
| retail.member.lifecycle.v1（後続で必要な場合） | member Outbox / 限定groups | memberId、旧会員・退会requestId。#14/#17のprepare/commitを置換しない、必要時だけ追加 |

dev公式apache/kafka JVM版単一KRaft、partitions=3, RF1/minISR1、broker非公開、producer/consumerを用途別に分離。prod想定MSK複数AZ/RF3/minISR2、TLS/IAM/ACL等は#24と実際のバージョン互換確認。topic dev保持7日、DLT30日の初期案、本番は復旧・再投入運用と停滞監視に応じ設定。Kafka保持と証憑法定保存は別。注文成立/取消は基幹売上計上しない。基幹は出荷/金融返品イベントを受け台帳計上、ポイントは別groupで注文成立/出荷/取消/返品を順序どおり処理。OrderAcceptedは予約の会員・checkout・使用ptを照合してorderIdを固定し、利用0ptでも受信順序を記録（売上/ポイント残高変動なし）。ポイント側は先行注文sequence未適用の後続イベントを保留・再送し、予約紐付けとsequence記録を同一TX。基幹側は成立/取消で売上を計上しないがUC11/UC12で順序を永続記録する。schemaはUTF-8 JSON、版1をGit管理し、互換性を壊す変更は新version。想定外schema/eventは黙って補完しない。

### イベント項目契約

共通envelope：schemaVersion(1), eventId(UUID不変), eventType, source=ec, orderId, memberId（ポイント向け内部識別子、基幹レポートに露出しない）, orderSequence(注文内単調増加), occurredAt(UTC時刻), businessKey（業務操作一意）, correlationId, payload。元eventId/businessKey/payloadは再送・DLT再投入で変更しない。

| イベント | payload |
|---|---|
| OrderAccepted | checkoutId, pointReservationId（使用時のみ/null）, reservedPoints。orderIdはenvelope。売上なし |
| OrderCancelled | cancellationId, pointReservationId, reservedPoints。orderIdはenvelope。必要な解除、売上なし |
| OrderShipped | shipmentId, currency=JPY, pointReservationId（使用時のみ）, grossAmount, pointDiscountAmount, chargeAmount（値引後税込請求）, taxAmount, netSalesAmount, earnedPoints, earnRuleVersion, lines |
| ReturnRefunded | returnId, originalShipmentId, currency=JPY, 元取引配賦に基づくgross/pointDiscount/charge refund/tax/netSalesAmounts, usedPointsReturned, earnedPointsRevoked, lines |

出荷line：lineId, lineType PRODUCT/SHIPPING, skuId/skuName/commonCategoryId/categoryName（商品行）, quantity, grossAmount, pointDiscountAmount, chargeAmount, netSalesAmount, taxAmount, taxRateBasisPoints, usedPoints, earnedPoints。返品line：originalLineId, same lineType, quantity, resellableQuantity, 元配賦amounts/taxRateBasisPoints, usedPointsReturned, earnedPointsRevoked。送料行は別区分（quantity=1、SKUなし、使用/付与0）。税率bps 1000=10%、800=8%、100=1%。非負整数円・数量/金額・元明細配賦/合計一致を検証する。#17のポイント配賦契約（PO合意・bc8733e）：元出荷明細の同一SKU数量Q、使用/付与それぞれの総pt Pについて固定通番1..Qへ均等整数配賦、余りは若い通番から1pt。ECは金融返品確定順に既済数量kから今回n個を採用し、F(k)=floor(P/Q)×k+min(k,P mod Q)による差F(k+n)−F(k)を使用返還/付与取消のイベント値とする。ポイント側は元明細P/Q・先行返品記録・今回数量で照合し、全量返品時に元Pと一致させる。例Q=2,P=1の1個ずつ返品は1pt,0pt。イベントの既存line合計とquantityで表現できるため追加wire項目は不要。返品確定順が逆転した場合は先行sequenceを待つ。返品の負符号は基幹で一度だけ変換。原価、配送PII、領収書PDF、生token、PAN/CVCは送信しない。schemaは [order-event schema](events/order-event.v1.schema.json)、サンプルは [fixtures](events/fixtures/README.md) に定義。

## 7. Outbox・Consumer・復旧

```mermaid
flowchart LR
  O["EC確定TX"] --> OB["Outbox 同一TX"]
  OB --> P["Producer claim/publish"]
  P --> K["order-events.v1"]
  K --> C["core consumer"]
  K --> PT["point consumer"]
  C --> API["原価API"]
  API --> DB["台帳+dedup 同一TX"]
  PT --> PB["残高履歴+dedup 同一TX"]
  C -. "有限retry後" .-> D1["core DLT"]
  PT -. "有限retry後" .-> D2["point DLT"]
  D1 --> R["担当者原因解消・監査付き再投入"]
  D2 --> R
  R --> K
```

Outbox列案：event_id UUID PK、order_id、order_sequence UNIQUE(order_id,sequence)、business_key UNIQUE、event_type/schema_version、payload不変、occurred_at、state PENDING/CLAIMED/SENT、attempt_count,next_attempt_at、lease_id/lease_until（対）、sent_at,last_error_code。INDEX(state,next_attempt_at)。外部通信なしの業務TXで確定取引と同時追加。配信は短いDB TXでclaimし、外部送信・Kafka ack確認後、同じ処理権/版でSENT更新。応答喪失/DB障害なら同じeventId・payloadの再送、注文内先行未送信を追い越さない。旧担当の遅延応答は新世代を上書きしない。Kafka idempotent producer・acks=all、DB/Kafka分散TXは求めずat-least-once。送信枯渇や滞留は検知し未送信記録を失わない。

Consumer：schema/正本UUIDのwire表記、Kafka keyとorderIdの一致、イベントID・業務キー/元取引・金額を検証（[共通契約](ORDER_EVENT_ID_CONTRACT.md)）、必要原価参照はDB TXの外、注文進捗行のロックと元売上行ロック下で再照合・台帳+dedup+順序記録を同じTX、その後offset確定。注文内sequence=1の成立から連続適用し、DLT等で欠番がある場合は後続を保留（再試行上限超過ならDLT）。同じ元出荷/明細の一部返品が複数ある場合も前の返品の処理を飛ばさない。DB commit済みoffset未確定は同一業務の冪等結果。同一eventId別payload・別eventId同一業務キー不一致・原価欠損・元売上未計上は不整合を成功扱いしない。ポイント側も同一履歴TX。有限backoff（例1s,5s,30s、max.poll.interval等を検証）、恒久不正即DLT。上限超過後は該当group専用DLTへのpublish ackを確認してから元offset確定。DLT発行不明/不通の場合は元offsetを進めない。元売上失敗後の後着返品も保留/失敗隔離。

監視：Outbox未送信数/最古時刻、consumer lag、DLT件数・最古・原価エラー・滞留。原因対応後、権限限定の担当が同じ元topicへ同一orderId/key/eventId/businessKey/payloadで手動再投入（元売上を先に再投入し後続返品を確認）。replayAttemptをheader等に付与し監査、元payloadを書換えない。別groupに再配送されても冪等、再投入成功≠計上成功を区別して実状態を照合する。壊れたpayload/業務金額の訂正は別の承認済み業務訂正イベント設計。元DLTの二重処理/監査の重複を防ぐ。原価同期専用バッチや自動無限DLTループは増やさない。

## 8. 実装分割と受入

| Issue | 主先行依存（全件 #19 完了） |
|---|---|
| #108 Kafka foundation/topic | 合意済み設計 |
| #107 core-service foundation | #22 #67 #94 |
| #104 core-admin BFF foundation | #23 #67 #94 |
| #105 基幹原価参照API | #50（商品原価版設計） |
| #106 EC Outbox Producer | #48 #108 |
| #111 台帳/原価snapshot | #107 |
| #110 core Consumer | #108 #105 #106 #107 #111 |
| #109 core-admin認証 | #104 #37 |
| #113 レポートAPI | #111 #110 #109 |
| #112 基幹レポート画面 | #109 #110 #113 |
| #114 手動DLT/replay | #110 #91 #87 |

既存#76/#79/#80/#100の業務Outboxは#106、#91/#87ポイントconsumerは#108/#106（#91は#88も）、#83購入E2Eは#106/#110/#88/#91/#92、#103返品E2Eは#110/#113/#114/#112を追加。#105商品契約は#116、EC発行とAPI/ERDは#117に整合。Consumer実装は契約fixtureから先行し、EC実業務Producerとの循環依存を作らない。詳細設計成果のPOレビューを実装前に行う。

受入：正常出荷→売上/ポイント、取消→売上なし、部分/全返品→赤伝、原価/税率改定後も元版/額、再販不可損失、日/月/期間・SKU/共通分類/税率別/送料/値引/カード/純額一致。DB・原価API・Kafka停止、Outbox送信後応答喪失・consumer commit後offset失敗、重複event/別ID同一業務、元売上先着前返品、DLT送信失敗・回復と手動再投入を実Kafka/PGで試験。スタッフrole別、顧客/ECスタッフ拒否、原価値が非許可API/画面/ログ/EC公開レプリカに漏れない。インフラのdev/prod差分は#24。
