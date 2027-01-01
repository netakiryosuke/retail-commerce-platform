# EC Checkout・OrderのHTTPレスポンス照合と設計判断候補（#250）

**PO確認待ち・既存契約未変更・実装しない。** 対象：ECの本人Checkoutと本人/権限あるスタッフのOrder。出荷・返品単独APIのレスポンス設計は別候補とする。現行のRequestBody、HTTP Method、UC署名、認可、ERD/DDL、状態遷移、金額/税/ポイントの業務契約はこの文書では変更しない。

## 1. 照合した正本と対象

- 照合基準 main `839517da122e12911d1e505729716a63ac1e48be`。承認済み設計Issue #15（商品・価格・税）、#16（注文・決済・出荷）、#17（ポイント）、#117（EC詳細設計）、#155（正本ID/整数）および [EC UC](EC_API_ERD_USECASES.md)、[EC物理ERD §3–4](EC_PHYSICAL_ERD.md)、[ECモデル §3](EC_DATA_MODEL.md)、[注文設計 §5–7](ORDER_PAYMENT_SHIPMENT.md)、[ポイント契約 §3–4](POINT_LIFECYCLE.md)、[価格・税契約 §4](PRODUCT_PRICE_TAX_INVENTORY.md)。
- [EC OpenAPI](api/ec.openapi.json) の `Checkout/CheckoutLine/Order/OrderLine/OrderPage` と [Checkout開始](api/ec/create-checkout.md)・[照会](api/ec/lookup-checkout.md)・[更新/取消](api/ec/update-checkout.md)、[注文検索](api/ec/search-orders.md)・[照会](api/ec/lookup-order.md)・[状態更新](api/ec/update-order.md)。
- 実装済み [OrderLine](../services/ec/src/main/java/com/netakiryosuke/ec/domain/entity/OrderLine.java) の19属性、Bean Validationと相関条件を確認。照合時点では同じentity配置のCheckout/CheckoutLine/Orderは存在しないため、これらの記述は実装済みとみなさず承認設計/ERDに基づく。決済試行UC41〜43は独立PaymentAttempt（応答で決済確認中/確定結果を示す）。Checkout/Orderの属性をPaymentAttemptに複製しない。
- UC37 start(CartId,List<SkuId>,IdempotencyKey)、UC38 lookup(CheckoutId)、UC39 update(Checkout,long,IdempotencyKey)、UC40 cancel(CheckoutId,long,IdempotencyKey) は CheckoutApplicationService。UC44 search(...,Pageable)、UC45 lookup(OrderId)、UC46 prepareShipment(OrderId,long,IdempotencyKey)、UC47 cancel(OrderId,long,IdempotencyKey)、UC68 completeDelivery(OrderId,long,IdempotencyKey) は OrderApplicationService。いずれも既存Domainを返す。HTTP 201/202/200、Idempotency-Key、ETag/If-Match、PATCHの部分更新/状態別振分は維持する。

## 2. 注文明細19属性の現在の対応

| Domain OrderLine | 現在のOrderLine HTTP | 提案（PO確認） |
|---|---|---|
| orderId | 外側Order.idのみ | 同じOrderの明細自身の業務参照として追加（他注文ID不可） |
| lineId | lineId | 維持。永続注文明細ID、源Checkout行/Shipment行と別 |
| sourceCheckoutLineId | なし | 追加。固定元Checkout行ID（親checkoutIdとの組で照合） |
| skuId | skuId | 維持 |
| commonCategoryId | なし | 追加。会社共通分類の固定ID、販促分類/税分類と混同しない |
| categoryName | なし | 固定共通分類名を追加 |
| skuName | name | 既存HTTP aliasを維持。固定SKU名 |
| quantity | quantity | 維持。正の整数 |
| priceYen | なし | 固定単価（円）を追加、税込総額と別 |
| priceType | なし | INCLUSIVE/EXCLUSIVEを追加（実Domain PriceType enum） |
| adoptedPriceVersionId | priceVersion | alias維持。採用版UUID、現行版ではない |
| quoteTaxRateBps | taxRateBps | alias維持、注文確認時の見積税率と明記（Domain 0〜10000）。出荷時確定税率で上書きしない |
| pointEarnAllowed | pointEarnAllowed | 維持。共通/EC双方の合成済み可否 |
| pointRedeemAllowed | pointRedeemAllowed | 維持。共通/EC双方の合成済み可否 |
| pointRuleVersion | なし | 追加。注文確認で採用した不変ルール版（EC既存1〜200文字、完全一致） |
| grossAmount | grossAmount | 維持。値引前税込商品総額 |
| usedPoints | usedPoints | 維持。保証/利用数、1pt=1円 |
| allocatedDiscount | なし | usedPointsと同値がDomain不変条件。重複追加しない理由を明記、値引額の別名を増やさない |
| chargeAmount | chargeAmount | 維持。値引後税込商品額 |

現状HTTPにはさらに `taxAmount`（「見積税額」）と `shipmentLineId` があるが、実OrderLineには税額・税抜額・獲得数・出荷行IDはない。税・ptは計算スナップショット/別集約の正本、shipmentLineIdは同注文の確定Shipment PRODUCT行からの一意な対応であり、HTTP名のために偽のDomain属性を作らない。実OrderLineは usedPoints=allocatedDiscount≤grossAmount, chargeAmount=grossAmount−allocatedDiscount、利用不可なら0を保証。単価・税区分・採用版・明細識別・分類名称を現行商品から再計算しない。

## 3. CheckoutLine・集約参照と金額の不足

| 現在足りない/曖昧な属性 | 承認ERD/契約の正本 | 提案 |
|---|---|---|
| priceYen, priceType | checkout_lines.unit_price_yen/price_type | OrderLineと同名/意味、見積採用単価・内外税を返す |
| quoteTaxRateBps | quote_tax_rate_bps、HTTP taxRateBps | 別名を増やさず現HTTPを見積として明示、上限10000 |
| netAmount, earnedPoints, pointRuleVersion | net_yen/earned_points/point_rule_version | 同じ見積版の値を追加。earnedPointsは見込であり残高ではない |
| taxAmount, grossAmount, chargeAmount, usedPoints, priceVersion | tax_yen/gross_yen/charge_yen/discount_yen/price_version_id | 維持。usedPoints=discount_yen、値引後税込から税額を引く |
| pointEarnAllowed/pointRedeemAllowed | common/ECの各flag | 4つの内部設定値を新たにUIへ公開せず、現行どおりAND済み業務判定。版/結果を固定 |
| checkoutId、cartId、cartVersion、createdAt、requestedPoints | checkout_lines/checkouts | 本人のCheckoutに必要な元参照と採時/要求ptを追加候補。checkoutIdは親idのaliasでなく明細所属識別、cartIdは本人の元カートのみ。checkout state版と quoteVersion は別。cart line version等の内部競合用詳細は必須公開ではない |
| quoteId | checkouts.quote_id / payment_attempts.quote_id | 同一採用見積を識別する業務参照として追加候補、注文候補ID/処理権/外部キーとは区別。未成立ならnullを検討 |
| taxVersionId/productVersion | checkout_lines.tax_version_id/product_version | 税率・商品版を見積と結び付ける業務根拠。希望する場合は既存正本版のみ公開、現行商品版への参照や税分類条件の内部判定データ流用はしない |
| name/commonCategoryId/categoryName | 現CheckoutLine HTTP name、注文成立時order_linesの固定名/分類 | Checkout物理ERDに名称・共通分類snapshot列がない。現行価格/商品変更後に過去Checkout名を引き直すと見積の意味が変わる。固定済み値をどこに置くか（固定見積保存又は明示的設計差分）要確認。未確定列を実装済みと扱わない |
| Order.checkoutId/attemptId/lastTradeCompletedAt/earnedRuleVersion | ec_orders列 | 本人/認可スタッフの成立取引参照・最終取引完了日、採用ルール版を追加候補。attemptIdは成立試行IDのみ、PSP参照は含めない。ルール版は明細と一致する同一採用版、重複の扱いはPO確認。未完了時の完了時刻はnull |

checkout_linesには quote tax/net/付与見込があるが、order_lines/ec_ordersには見積税額・税抜額・見込付与数の固定列がない。成立Orderから checkout_id/attempt_id と source_checkout_line_id を辿れば、注文採用のquote_id/versionを持つ凍結済みCheckout見積に照合できる。**推奨：** 成立TXで採用版一致・全明細1対1・所有権を保証したうえで、成立済みCheckoutの非PII固定見積をOrder側参照正本にする（配送PIIは成立TXで必ず消去、復元禁止）。その保持・不変性が正本契約で保証できないなら「注文時見積スナップショット保存」を先に別設計/ERD審査する。現状の物理列に架空のtax/net/earnedを実装したり、現行マスタで再計算、BFFで税を再配賦する案は採らない。#16 §7の経過措置判定に必要な販売条件提示日/版・申込/契約変更・販売形態・税区分・課税時期の証跡についても、現物理ERDで必要情報の正本/保持が十分かを確認し、不足する場合は別設計/ERD審査を先行する。経過措置を通常税率に優先し、必要証跡または適用税率が欠損/不明の場合は出荷確定を停止する。出荷操作日時のみから法的譲渡時期を決めつけず、応答やBFFで税率を推測補完しない。

## 4. 状態別の同一時点スナップショット（POの主要判断）

現行 `amounts.taxAmount/netAmount/earnedPoints` の説明は見積/確定混在、OrderLine.taxAmountは見積と記載されている。出荷後に一方だけ最終値へ切替えると、税・税抜・付与・明細合計が一致しない。税率改定時も顧客の固定請求総額は変更禁止。オーソリ/ポイント予約成功と出荷/売上/ポイント台帳反映は別。

**推奨案 A：** 固定購入額を表す `amounts` は既存grossAmount/pointDiscountAmount/shippingAmount/chargeAmountを保持し、taxAmount/netAmount/earnedPointsを見積版の値として明示する。Checkout/OrderLineに同じ見積のnetAmount/earnedPointsを追加。`taxRateBps`も見積版のまま。Orderは別の nullable `confirmed`（taxAmount/netAmount/earnedPoints＋確定業務日時/出荷参照）と各商品OrderLineの nullable `confirmed`（確定taxRateBps/taxAmount/netAmount/earnedPoints）を返す候補。既存OrderLineトップレベルの required-nullable `shipmentLineId` は維持し、確定出荷PRODUCT行への唯一の元参照として使用する。`confirmed` と同じ確定出荷スナップショットから解決し、未確定は両方null、確定時は対応明細から得た既存shipmentLineIdと一致する。参照IDを confirmed 内にも重複追加する必要はない。商品税込総額/値引/請求/数量を確定部分に重複せず、同じOrderから参照可能。Orderのquote/confirmedを混同せず、出荷後も購入時の提示・採用版を追跡できる。確定集計は出荷単独レスポンスの仕様を先取りせず、同注文のCONFIRMED shipmentと対応する確定商品明細から同一スナップショットで読む。

**代替案 B：** `amounts` とlineの税/net/付与項目を同時に「現在の1時点」に切り替え、明示的な `calculationPhase=QUOTE/CONFIRMED` を必須化する。実装は見通しやすいが、出荷前の見積を同じOrder応答から得られず、常に見積と読む既存説明も意味変更となる。Aを推奨する。未実装HTTP契約の意味/型変更は必ずPO合意後に反映する。

| リソース/状態 | 返すべきもの | 未確定の区別 |
|---|---|---|
| Checkout REQUESTING（202確認中） | 永続化済みの本人受付、元カート/明細、現在の見積が実在する場合はそのスナップショット | 引当/期限/配送先は未確定可。全値が揃わない時に0円・0pt・任意税率で偽装しない。現行Schema lines/amounts必須非nullとの齟齬はPO要確認（実在する初期見積をREQUESTING作成TX前に生成して必須のまま維持できるならその案、できない場合はquote/amounts等nullableな状態条件を明記する案）。確定金額/出荷情報なし |
| Checkout OPEN | 適用価格/税/pt版・本人が確認する現見積。配送先/希望pt変更でquoteVersion更新 | 選択前住所null可。見積は確定税・実獲得ではない。額不一致なら再確認 |
| Checkout PROCESSING/FINALIZING | 試行に採用した固定quote_id/versionの額と状態のみ | UNKNOWN/PENDINGを成功扱いしない。orderIdは実Order成立前null、候補orderIdは非公開 |
| Checkout COMPLETED/EXPIRED/CANCELLED | 当該Checkoutの凍結済み最終見積/結果（存在時のみ） | 配送先必ずnull（同TX消去）、復旧/冪等再取得でも復元不可。COMPLETEDのみ正規orderId、未成立終端null。出荷確定税/獲得数に差し替えない |
| Order ACCEPTED/PREPARING/SHIPPING_PENDING/PAYMENT_ATTENTION/CANCEL_PENDING/CANCELLED | 成立時固定金額、同じ採用見積/Order明細/版。取消も元金額を消さない | 確定shipmentがないためconfirmed=null、shipmentLineId/shippedAt=null。capture済みだけで確定扱いしない。獲得見込は台帳未反映 |
| Order SHIPPED/DELIVERED | 変わらない購入条件と、同注文CONFIRMED shipmentの確定tax/net/earnedと商品対応 | 確定ptはECが出荷事実として固定した付与数で、PointAccountへの反映完了を保証しない。返品は別取引、元値を上書きしない |

税額は値引後税込を税率別に合算した一回の切捨て・安定配賦。同じ時点で order.amounts.taxAmount/netAmount に含む送料分と、商品のline税/netが一致するようにする。見積送料税/netは `合計税/net−商品明細合計` として非負の既存派生値を返す候補（送料額は既存、送料にptなし）；出荷確定は同一の確定送料行から取得。送料見積の税率/版が物理ERDに存在しないなら推測で補完しない。送料を商品の返品対象明細に混ぜない。

合計不変条件：grossAmountは商品税込合計、pointDiscountAmountは商品usedPoints合計、chargeAmount=grossAmount−pointDiscountAmount+shippingAmount、netAmount=chargeAmount−taxAmount、税率別配賦合計と税額一致、earnedPointsは付与可商品の値引後税抜合計を採用ルールで算出した配賦総数。送料は獲得/利用対象外。整数安全上限 M=9007199254740991、overflow/矛盾は明示的失敗、欠損を0で代替しない。計算phase内で見積/確定を混在させない。

確認例（案A、経過措置対象外の設計例、法令判断の追加ではない）：

- 内税単価1,100円×1、50pt使用、送料0円、税込請求1,050円。見積8%：tax=77、net=973、付与見込9pt（100円1pt）。出荷確定1%ならcharge=1,050のまま、tax=10、net=1,040、付与確定10pt。固定単価/採用版/使用ptは不変、台帳反映は後続。
- 現行MDの税込商品1,000円/100pt利用/送料300円（同じ10%を仮定）は、税込900+300=1,200、税率別税109、税抜1091。最大剰余配賦では商品税82・送料税27、商品税抜818・送料273、獲得見込8ptとなる。現行MDの一部の例は商品税81（送料税28と暗黙）でこの配賦と不整合。送料も同率であることを例で明示し、正式スキーマ更新時に全6個別MDとOpenAPI例を同時修正する（今回は変更しない）。

## 5. API側の非公開境界（PO確認事項）

- `ec-api / customer.checkout` は検証済み本人のCheckout/元Cartのみ、顧客tokenから内部memberIdを解決し、URL/bodyのmemberIdや推測可能IDで所有権を代用しない。注文は `ec-api / order.read` の本人又は適切なstaff role＋対象・用途、PATCH `order.transition` に staff.order.prepare / staff.order.delivery.confirm / customer.order.cancel を重ねる既存認可を保持。スタッフの遷移権限だけで配送先閲覧を許したことにしない。
- 既存UC44は検索結果の個人情報限定とする一方、search-orders.mdの応答例はdeliveryDestination全属性を含む。**推奨：** 検索は配送PIIを一律omit/nullable（POで形式決定）、詳細/状態更新成功は本人または注文配送情報アクセス権・必要なケース/MFA/監査を満たした場合のみ。検索結果のPIIをBFFで消す設計は禁止。退会・保全・マスク済み配送先は現契約の対象外アクセスを拒否、再登録で旧会員IDの取引を移さない。
- 一般レスポンスのmemberId（本人以外の内部識別子）、inventoryReservationId、pointReservationId、pspAuthorizationId、candidateOrderId、外部冪等操作キー/ハッシュ、process lease、権限内部データ、PAN/CVC/生PSP token、原価/粗利は含めない。会員IDがスタッフの業務上必要な場合は別途その用途・認可を明示して合意。商品価格版/ルール版/税率版は機密値ではないが、対象本人の固定採用版だけに限り未公開未来価格や他注文を返さない。
- Checkoutの配送先は購入受付中の本人だけ、COMPLETED/EXPIRED/CANCELLED遷移TXで即時NULL。応答喪失後の冪等再取得・監査・ログ・キャッシュに過去配送PIIを復活/複製しない。Order側の配送PIIは別記録で認可/マスク/保全を維持。Response用変換はこの情報開示境界・サーバー管理項目・別集約の確定値に限り理由がある。画面別DTOやRepositoryの画面投影は採らない。
- Requestは既存CheckoutCreate cartId/skuIds、CheckoutPatch配送先/希望ptまたは取消、OrderPatch許可状態のみ。単価/価格版/税率/獲得数/注文ID・サーバ版・所有者/操作キーを書き換える入力は追加しない。

## 6. POに確認する判断と実装時の検証

1. 19属性の対応・alias維持・同値項目の非重複を承認するか。Checkoutの固定名称/分類、quote/元checkout参照、Orderの採用試行ID・取引完了時刻・ルール版を正当な通常業務情報として返す範囲を決める。
2. 見積と確定を別に表現するA（推奨）か単一phase Bか。REQUESTINGで未生成見積のnullを許すか、それとも実在初期見積を永続化して従来必須型を維持するか。固定Checkout見積を正本にしても保持・不変性の保証が不足するなら別の設計審査が必要。
3. 検索/遷移の配送PIIをomit/nullのどちらで統一するか、詳細の権限と既存保全の維持を確認する。内部参照IDは原則非公開。
4. 正式設計差分を独立レビュー・PO承認後、六つの個別MD／OpenAPI、必要な設計/ERD（新規保存が必要と合意した場合のみ）を整合。#60計算、#73/#76/#77決済・受付、#80出荷、#81注文照会・管理画面と割当、#250全体は継続。AP/Domain/Infrastructureの承認済み実装は本候補待ちで停止不要、未承認Presentationを確定しない。

実装テスト：価格版・内外税・SKU/分類改定後も固定値一致；見積・確定税率変更の混在防止；税率別切捨て/最大剰余と送料 tax/net/獲得除外、0円請求/送料のみ/利用不可SKU/ポイント全額/複数明細、M境界/overflow；quote_id/version不一致、別checkout/別order/別Shipment行・送料行を返品元としない；REQUESTING/UNKNOWN/終端/取消/SHIPPING_PENDING/captureのみ/CONFIRMED全状態でnull・同一時点・immutable値；金額変更PATCH/未知フィールド拒否、横断会員・スタッフ権限・MFA/ケース・BFF外からのアクセス拒否；Checkout終端PII消去と冪等再取得/ログ非露出、Order検索PII非露出/マスク済み再登録旧取引拒否；出荷Outbox後の非同期未適用時も実残高・付与成功を偽装しない。正式OpenAPIの例・条件付きschema、Harness/Spectral、実DB/Keycloak/Kafkaを該当段階で検証する。
