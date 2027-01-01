# EC出荷・返品レスポンスの設計判断案（#250、未承認）

対象は #117 の UC48–54 の正常レスポンス表現のみ。監査基準 main `a9408a783e8b05c7b15b0d88e14a9548f4fad8c6`。**本書はPO判断用の候補であり、API変更承認や実装指示ではない。** 現行OpenAPI・個別API・UC署名・ERD/DDL・実装・権限・requestは変更しない。#80/#97/#100の既存業務契約を維持する。

## 根拠と影響範囲

[EC UC48–54](EC_API_ERD_USECASES.md#3-注文出荷返品証憑)、[物理ERD §4–5](EC_PHYSICAL_ERD.md)、[データモデル](EC_DATA_MODEL.md)（出荷行132–133、返品行176–186）、[#16 出荷](ORDER_PAYMENT_SHIPMENT.md)、[#18 返品](RETURN_REFUND_RECEIPTS.md)、[#19 元取引・イベント](CORE_SALES_EVENTS.md)、[#155 正本ID/数値](ORDER_EVENT_ID_CONTRACT.md) を照合。実装済み [OrderLine](../services/ec/src/main/java/com/netakiryosuke/ec/domain/entity/OrderLine.java) は注文成立時の19固定属性のrecord（quoteTaxRateBpsは0–10000、allocatedDiscount=usedPoints、chargeAmount=grossAmount−allocatedDiscount）。出荷・返品の集約/明細についてはこの時点のmainで実装を確認できていないため、以下は承認済み業務/ERDと公開レスポンスとの比較であり、実Java署名は仮定しない。OrderLineの確定税額・shipmentLineId等は別途 #250/#60で扱い、本案では注文応答を変更しない。

| UC/操作 | 現在の正常応答 | 対応する個別API |
|---|---|---|
| 48 POST /shipments | 201/202 Shipment | [出荷確定](api/ec/create-shipment.md) |
| 49 GET /shipments/{shipmentId} | 200 Shipment | [出荷照会](api/ec/lookup-shipment.md) |
| 50 GET /order-returns | 200 ReturnPage.content: OrderReturn[] | [返品検索](api/ec/search-order-returns.md) |
| 51 POST /order-returns | 201 OrderReturn | [返品登録](api/ec/create-order-return.md) |
| 52 GET /order-returns/{returnId} | 200 OrderReturn | [返品照会](api/ec/lookup-order-return.md) |
| 53/54 PATCH /order-returns/{returnId} | 200/202 OrderReturn | [検品/取消](api/ec/update-order-return.md) |

正本は [ec.openapi.json](api/ec.openapi.json) の `Shipment`、`OrderReturn`、`OrderReturnLine`、`ReturnPage`。各同型成功応答と例を同時に整合させる。

## 1. 出荷集約：提案する追加属性

既存のid/orderId/state/shippedAt/amountsを維持。通常スタッフの認可済み出荷業務属性を返し、表示整形はBFFで行う。

| 対応する物理属性 | 応答候補（名前は仮） | 意味・制約 |
|---|---|---|
| order_shipments.operational_date | operationalDate | date/null、出荷業務日。未確定はnull、現在日付から補完しない |
| order_shipments.version | version | 非負安全整数、出荷自身の版。POST If-Matchの親Order版と混同しない |
| shipment_lines | lines: ShipmentLine[] | 出荷に実在する明細。確定済みPRODUCT＋該当時SHIPPING、送料は最大1行 |
| (shipment_id,line_id), source_order_line_id | lines[].lineId, sourceOrderLineId | UUID。lineIdは出荷自身のID、元注文行と別namespace。親idと組で同定。SHIPPINGの元注文行はnull |
| line_type, sku_id, common_category_id, sku_name, category_name | lineType, skuId, commonCategoryId, skuName, categoryName | PRODUCT/SHIPPING。商品は確定snapshot、送料は該当しない商品属性null、現行商品マスタ再照会で補完しない |
| quantity, gross_yen, discount_yen, charge_yen, tax_yen, net_yen, tax_rate_bps | quantity, grossAmount, pointDiscountAmount, chargeAmount, taxAmount, netAmount, taxRateBps | 固定数量・元配賦、税率bps 0–10000。税/税抜値は出荷確定値であり注文見積と別 |
| used_points, earned_points, earn_rule_version | usedPoints, earnedPoints, earnRuleVersion | 固定ptと採用ルール版。送料は数量1、値引・利用pt・付与ptは0（#19）、ルール版の非適用表現は要確認 |

**決定S1：状態表現。** データモデルにはPENDING/CAPTURED/CONFIRMED/PAYMENT_ATTENTION等、現在のShipment wire enumはCAPTUREDなし。A: staff-only UC48/49で実際のCAPTUREDを追加公開（推奨、capture成功と出荷確定を区別）、B: PENDINGへ明示的な意味のある投影を維持し理由を記す。いずれもcapture済みをCONFIRMED/SHIPPEDと扱わない、ゼロ請求を架空capture扱いしない。他状態・遷移は#16/#80で明確化し、未合意のenum追加/変換を行わない。

**決定S2：確定前の属性。** データモデルでは確定明細・税/出荷時刻・業務日をCONFIRMEDとともに保存。A: 確定前に実在する明細がないならlines=[]、shippedAt/operationalDate=null、既存amounts内の見積/固定請求額の意味を明記（推奨）、B: lines=nullで未取得を明示し、実在する空集合と区別。確定前にDBに存在しない配賦を0、注文見積または現在税率で捏造しない。CONFIRMEDでは実在する明細・日付必須。100商品上限＋最大1送料行のときlines最大101候補（現行注文lines上限100と実装整合を要確認）。grossAmountは既存wireが税込商品額、shippingAmountは別項目であり、物理gross_yen/明細合計の送料込み・別額の対応を確認して既存の意味を変えない。送料ルール版のnull/適用なしも確定する。

## 2. 返品集約：提案する追加属性

既存id/orderId/state/lines/reason/refundAmount/inventoryReturnState/version/requestedAtを維持。認可済み本人または許可されたスタッフには返品自身の明細・金融配賦を返してよい。

| 対応する物理属性 | 応答候補（名前は仮） | 意味・制約 |
|---|---|---|
| order_returns.decided_at | decidedAt | date-time/null、永続化された判断時刻。未判断null。取消時刻の扱いは要確認 |
| (return_id,line_id) | lines[].lineId | 返品自身の永続明細UUID、親return idと組で同定。元出荷行IDを兼ねない |
| (original_shipment_id,original_shipment_line_id) | lines[].originalShipmentId ＋既存originalLineId | 複合元参照。既存originalLineIdは確定出荷PRODUCT行ID/OrderLine.shipmentLineId、注文明細IDではない。別注文/未確定/送料を返品申請で拒否 |
| allocated_gross/discount/charge/tax/net | lines[].allocatedGrossAmount, allocatedDiscountAmount, allocatedChargeAmount, allocatedTaxAmount, allocatedNetAmount | 非負安全整数/null、元取引の固定配賦。金融開始前の未確定値null。0円確定とは区別 |
| allocated_used_pt/earned_pt | lines[].allocatedUsedPoints, allocatedEarnedPoints | 非負安全整数/null、返還予定の元使用pt／取消予定の元付与ptの固定配賦。ポイント残高反映を表す値ではない |
| first_unit_ordinal | lines[].firstUnitOrdinal | 正の安全整数/null、元数量内の固定通番開始。金融開始前はnull。公開する業務属性か内部調整参照かPO判断 |

**決定R1：配賦・時刻の確定段階。** A: 元の固定配賦は金融開始時に永続化された場合だけ返し、未設定nullと確定0を区別（推奨）、B: 金融成功まで配賦も非公開にするなら理由を明示。refundAmountは既存の確定返金額、金融処理中の固定配賦やPSP不明結果を成功とみなさない。decidedAtは検品判断（承認/却下）時刻を候補とし、本人取消も同じ属性に含めるか決める。店舗都合全返品時の送料返金が返品PRODUCT行配賦と別に存在するため、返金総額と明細allocatedChargeの単純一致や架空の送料申請行を新設せず、#18既存契約との対応を確認する。

**決定R2：検品・状態契約。** 現行ReturnInspectionLineはoriginalLineIdを指定し、ReturnInspectはstate(APPROVED/REJECTED)＋lines＋reasonCode、UC53署名はinspect(ReturnId,List<InspectedOrderReturnLine>,reasonCode,expectedVersion,idempotencyKey)。返品自身lineIdを今回応答に追加してもrequestは変更しない。A: 既存originalLineId入力を継続（推奨、同返品内の元行を照合）、B: 返品lineId入力へ変更するなら別契約変更としてrequest/UC/検証をレビュー。高位#18のRECEIVED/INSPECTED状態と現在のAPPROVED等の整合、明示stateと承認数量からの判断は別PO論点。現例のAPPROVED応答が承認数量nullである点は確定業務契約に合わせ、合意後に例を修正する。理由コードや検品結果をどのroleへ返すかもR3で決定。

## 3. 権限と意図的な省略（決定R3/S3）

- 出荷 UC48/49はスタッフのみ（`order.ship`/`order.ship.read`）、本人の返品入力用出荷行IDは既存Order UC45から取得。出荷レスポンス追加で顧客のstaff APIアクセスは増やさない。
- 返品 UC50/52は本人所有Order/Returnまたは適切に認可されたスタッフ（`return.read`）、UC51は `return.create` ＋本人期限内/確認済み代理。UC53/54は共通の `return.transition` に加え、UC53は `staff.return.inspect`、UC54は `customer.return.cancel` が必要。各UCは既存の `ec-api` audience・所有/スタッフ権限検証を維持する。検索も本人範囲限定、他注文/退会旧IDの通常ログイン復活なし、代理例外は既存の `Verified-Case-Ref` 条件と本人確認ケース・対象照合を維持し、Headerを元に権限を拡張しない。BFFを秘密保護の代替にしない。
- memberId/operatedBy/inspectedBy/verifiedCaseId・生案件参照、決済操作キー/PSP capture・refund ID、在庫外部操作ID、lease/内部監査/配送PII/原価は共通応答へ自動露出しない。captureId・inventoryShipmentId等の非秘密の業務参照をstaff運用上返す必要があれば、既存recovery.read等との責務/権限を個別確認して明示承認する。
- requesterKind、decisionReason、各行inspectionReason、firstUnitOrdinalは、A: 通常の本人＋スタッフ共有表現には件別の非秘密業務属性だけ（requesterKind/決定理由の安全な表現/固定通番を公開するかPO選択）、監査主体・ケース・内部理由は用途限定（推奨）、B: 同じエンドポイントでrole別返却を設ける場合は明確な認可/スキーマ根拠を要する。現行の返品申請 `reason`（1–1000 Unicodeコードポイント）は既存の本人・適切に認可されたスタッフ向け業務属性として維持し、理由入力にPIIが混在し得るため別の属性への複製、検索/例外/ログへの露出を避ける。生の監査理由を画面都合で返さない。原価・内部秘密の非公開は両案共通。

## 4. 合意後の実装前確認

S1/S2/R1/R2/R3/S3にPO回答を得た後で初めて現OpenAPIと6個別APIの成功応答・例・required/null/cardinality/UUID/安全整数を同時修正する。リクエスト、パス、ステータス、既存Header（ETag/Locationを含む）、認可、ERD、UC署名は別途承認なしに変更しない。JSON例をschema検証（申請直後・部分承認/金融処理中・確定0円・金融成功・送料有無、IDは正本型）し、既存非2xx/requests/operationIdと契約差分を照合、Harness OpenAPI全規約・独立設計レビュー・POレビューを得る。実装後はショートTX/復旧不明/元配賦/他人注文/スタッフ限定/退会後例外・非露出をHTTP/実DBで検証する。
