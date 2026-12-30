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
| 11 | SalesApplicationService / void recordOrderEvent(OrderAcceptedEvent event) | 売上未計上、注文sequence開始・業務キーの受信記録のみ、冪等 |
| 12 | 同上 / void recordOrderEvent(OrderCancelledEvent event) | 売上未計上、注文成立後の取消を順序付き受信記録、冪等 |
| 01 | 同上 / void postShipment(ShipmentEvent event) | イベント検証、同一業務キー、確定値と取得原価版のDomain台帳、冪等 |
| 02 | 同上 / void postReturn(ReturnEvent event) | イベント検証、同一業務キー、元明細・元原価/数量の返品台帳、冪等 |
| 03 | 同上 / Page<SalesSummary> summarize(LocalDate from, LocalDate to, SalesGrouping groupBy, Optional<SkuId> skuId, Optional<CategoryId> categoryId, Pageable pageable) | 売上/返品台帳のDomain集計・業務日、通常売上閲覧、原価非開示 |
| 04 | 同上 / Page<SalesDocument> searchDocuments(LocalDate from, LocalDate to, Optional<OrderId> orderId, Optional<DocumentKind> kind, Pageable pageable) | 売上/返品伝票検索、通常売上閲覧、原価非開示 |
| 05 | 同上 / SalesDocument lookupDocument(DocumentId id) | 単一伝票と元伝票参照の照会、原価非開示 |
| 06 | 同上 / Page<MarginSummary> summarizeMargins(LocalDate from, LocalDate to, SalesGrouping groupBy, Optional<SkuId> skuId, Optional<CategoryId> categoryId, Pageable pageable) | 原価/粗利専用権限、元版/返品損失、想定粗利 |
| 07 | IntegrationRecoveryApplicationService / Page<FailedEvent> search(ConsumerGroup group, FailureStatus status, Instant from, Instant to, Pageable pageable) | 有限retry後の連携失敗検索、許可groupと最小メタデータ |
| 08 | 同上 / FailedEvent lookup(FailureId id) | 単一失敗の原因/状態照会、許可group |
| 09 | 同上 / EventReplay retry(FailureId id, String reasonCode, IdempotencyKey key) | 明示手動再投入、監査、不変payload・元キー |
| 10 | 同上 / EventReplay lookupReplay(ReplayId id) | 再投入・計上確認の結果状態照会 |

基幹のUCと公開業務メソッドを利用目的ごとに一対一（12件）とする。UC01から呼ぶ商品マスタ原価参照は外部基盤のUC（商品マスタ SkuCostApplicationService / List<SkuCost> lookupEffectiveCosts(List<SkuId> ids, Instant occurredAt)）であり、基幹自身のUCとして重複計上しない。基幹側Application Port CostLookupPortで抽象化し#116と整合する。

SalesApplicationServiceは売上Domain単位に凝集し、CRUD/レポートを理由に別のQuery Serviceを立てない。集計はDomainのSalesSummary/MarginSummaryを扱い、RepositoryのSQL集計結果もDomain値へ変換する。Controllerは業務リソースのHTTP表現を作成し、通常の表示整形はBFF。ApplicationServiceのMethod Security（@PreAuthorize）で従業員・機械の用途/対象・scopeを照合し、主体はSecurityContextから取得。イベント受口はInfrastructure、Kafka topic/group/schemaを検証の上ApplicationServiceを呼ぶ（外部HTTP計上APIを持たない）。原価API通信はDB TX外、台帳・受信冪等記録は同一TX。原価照会やraw DLTは経路別の許可権限、ECや通常売上スタッフに原価を公開しない。

## 4. 基幹DB ERD（設計案）

```mermaid
erDiagram
  SALE_DOCUMENT ||--|{ SALE_LINE : includes
  SALE_DOCUMENT ||--o{ RETURN_DOCUMENT : original
  RETURN_DOCUMENT ||--|{ RETURN_LINE : includes
  SALE_LINE ||--o{ RETURN_LINE : original
  ORDER_EVENT_PROGRESS ||--o{ INBOUND_EVENT : tracks
  INBOUND_EVENT o|--o| SALE_DOCUMENT : confirms
  INBOUND_EVENT o|--o| RETURN_DOCUMENT : confirms
  SALE_DOCUMENT {
    uuid id PK
    text order_id UK
    text source_shipment_id UK
    text event_id UK
    date business_date
    timestamptz occurred_at
    timestamptz posted_at
    bigint gross_amount
    bigint discount_amount
    bigint net_amount
    bigint tax_amount
    bigint card_amount
  }
  SALE_LINE {
    uuid id PK
    uuid sale_document_id FK
    text source_line_id
    text line_type
    text sku_id
    text common_category_id
    text category_name
    text sku_name
    int quantity
    bigint gross_amount
    bigint discount_amount
    bigint net_amount
    bigint tax_amount
    bigint charge_amount
    bigint used_points
    bigint earned_points
    int tax_rate_basis_points
    bigint unit_cost
    text cost_version
  }
  RETURN_DOCUMENT {
    uuid id PK
    uuid sale_document_id FK
    text source_return_id UK
    text event_id UK
    date business_date
    timestamptz occurred_at
    timestamptz posted_at
    bigint gross_amount
    bigint discount_amount
    bigint net_amount
    bigint tax_amount
    bigint card_amount
  }
  RETURN_LINE {
    uuid id PK
    uuid return_document_id FK
    uuid sale_line_id FK
    int signed_quantity
    int resellable_quantity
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
  ORDER_EVENT_PROGRESS {
    text order_id PK
    bigint last_sequence
    text state
    timestamptz updated_at
  }
  INBOUND_EVENT {
    text event_id PK
    text order_id FK
    bigint order_sequence
    text business_key UK
    text payload_hash
    text event_type
    timestamptz processed_at
  }
  REPLAY_AUDIT {
    uuid id PK
    text source_event_id
    text consumer_group
    text original_topic
    int original_partition
    bigint original_offset
    text actor_ref
    text reason_code
    text idempotency_key_hash UK
    text failure_id
    text state
    timestamptz occurred_at
    timestamptz updated_at
    text result
  }
```

INBOUND_EVENTは正常処理済みイベントのみ（売上を計上しないOrderAccepted/OrderCancelledの受信記録も含む）。DLT未解決は成功記録に入れない。UNIQUE(order_id,order_sequence)、sequence>=1、order_idはORDER_EVENT_PROGRESSへのFK。注文進捗行を作成・ロックし、last_sequence（初期0）+1のみを新規適用する。成功済みの同一eventId/業務キー/sequence・同一内容の再送はno-op、欠番は保留、同sequenceで別内容は不整合として隔離。状態INITIAL/ACCEPTED/CANCELLED/SHIPPEDを保持、成立→取消または出荷、出荷後は返品（SHIPPEDのまま）。異なる業務キーによる二重出荷・取消後出荷・出荷前返品は拒否。ORDER_EVENT_PROGRESSの更新とINBOUND_EVENT・必要な売上/返品伝票作成は同一TX。REPLAY_AUDITは元event未処理でも作成するためsource_event_idの物理FKなし、リカバリキー一意。売上伝票のorder ID・source_shipment_id（出荷イベントshipmentId、NOT NULL）・event ID各一意。売上伝票API sourceIdはsource_shipment_idを返す。返品のoriginalShipmentIdは永続化済み元出荷IDと注文ID・元行が一致することを検証し、不一致を孤立返品として隔離する。return伝票のsourceIdはsource_return_id。sale lineのUNIQUE(sale_document_id,source_line_id)、return IDとevent ID各一意。返品行は元sale lineと元明細数量内の単位・業務キー一意、元売上行ロックの下で累積返品絶対数量・金額/税/原価が上限以内。符号・再販数量<=返品絶対数・返品損失>=0・値引上限等CHECK。送料行はSKU/分類・原価版Nullable、原価0、別line_type。商品は分類/名前/ID/数量/原価版必須（未分類値は明示）。INDEX(business_date)、SKU/分類/税率、元伝票/元明細参照・複合業務キー、期間集計の必要索引。業務外部識別子は他DB FKなし。売上/赤伝の元値は不変、台帳・受信記録の同一TX、先行待ちを成功扱いしない。顧客PIIを不要に保存しない。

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

Consumer：schema/イベントID・業務キー/元取引・金額を検証、必要原価参照はDB TXの外、注文進捗行のロックと元売上行ロック下で再照合・台帳+dedup+順序記録を同じTX、その後offset確定。注文内sequence=1の成立から連続適用し、DLT等で欠番がある場合は後続を保留（再試行上限超過ならDLT）。同じ元出荷/明細の一部返品が複数ある場合も前の返品の処理を飛ばさない。DB commit済みoffset未確定は同一業務の冪等結果。同一eventId別payload・別eventId同一業務キー不一致・原価欠損・元売上未計上は不整合を成功扱いしない。ポイント側も同一履歴TX。有限backoff（例1s,5s,30s、max.poll.interval等を検証）、恒久不正即DLT。上限超過後は該当group専用DLTへのpublish ackを確認してから元offset確定。DLT発行不明/不通の場合は元offsetを進めない。元売上失敗後の後着返品も保留/失敗隔離。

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
