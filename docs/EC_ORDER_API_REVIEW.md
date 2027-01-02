# 成立Order API レスポンス設計（#250／B・Checkout設計承認後）

**PL（Dot）・後続レビュー候補。AのCheckout見積契約を先に確認。** [#450合意](https://github.com/netakiryosuke/retail-commerce-platform/pull/450#issuecomment-8308264766)、[#16 §7](ORDER_PAYMENT_SHIPMENT.md#7-固定した注文金額と税の改定またぎ)、[#17](POINT_LIFECYCLE.md)。基準 main `c952c1e9`、[現行API](api/ec.openapi.json)、[UC](EC_API_ERD_USECASES.md)。

| API | UC・既存ApplicationServiceメソッド | 成功応答 |
|---|---|---|
| GET /orders | UC44 注文検索・search | OrderPage（200） |
| GET /orders/{orderId} | UC45 注文照会・lookup | Order（200） |
| PATCH /orders/{orderId} | UC46 出荷準備・prepareShipment／UC47 取消・cancel／UC68 配送完了・completeDelivery | Order（200/202） |

Request、URI、権限order.read/order.transition・既存状態別権限、版・不明結果処理は変更しない。

## レスポンス差分

| 部分 | 変更 |
|---|---|
| lines | 実OrderLineの19業務属性をそのまま返す。name → skuName、priceVersion → adoptedPriceVersionId、taxRateBps → quoteTaxRateBps。orderId/sourceCheckoutLineId、commonCategoryId/categoryName、priceYen/priceType、pointRuleVersion、allocatedDiscountを追加。既存lineId/skuId/quantity/pointEarnAllowed/pointRedeemAllowed/grossAmount/usedPoints/chargeAmount保持。 |
| lines | taxAmountをquoteTaxAmountへ改名し、quoteNetAmount、estimatedEarnedPoints、confirmedTaxRateBps、confirmedTaxAmount、confirmedNetAmount、earnedPointsを追加。既存shipmentLineId保持。 |
| amounts | grossAmount/pointDiscountAmount/shippingAmount/chargeAmountを固定維持。見積はquoteTaxAmount/quoteNetAmount/estimatedEarnedPoints、出荷確定はconfirmedTaxAmount/confirmedNetAmount/earnedPointsとして区別。 |

ここで税・税抜・付与は見積/出荷の既存業務内訳を区別するだけ。新規DTOや集約を要求しない。付与確定数はポイント台帳の反映完了ではない。

## 例（amountsの全項目）

#16 §7の外税100円・注文時8%・出荷時1%（経過措置対象外の仮例）、送料/利用ptとも0。購入者への請求は変わらない。

| 項目 | ACCEPTED（注文成立） | SHIPPED（出荷確定） |
|---|---:|---:|
| grossAmount / pointDiscountAmount / shippingAmount / chargeAmount | 108 / 0 / 0 / 108 | 108 / 0 / 0 / 108 |
| quoteTaxAmount / quoteNetAmount / estimatedEarnedPoints | 8 / 100 / 1 | 8 / 100 / 1 |
| confirmedTaxAmount / confirmedNetAmount / earnedPoints | null / null / null | 1 / 107 / 1 |

lineのquoteTaxRateBpsは800固定、confirmedTaxRateBpsは出荷前null・出荷後100。出荷確定（SHIPPED/DELIVERED）時だけ親/全行の確定内訳とshipmentLineIdが非null、他状態では全null。確定済み0は整数0。送料は親集計に含め、商品行に重複配賦しない。

## 正本データと境界

- 見積は当該Order/Attemptに結び付くCheckout最終固定版、出荷後の確定額は同注文で唯一の確定Shipment/対応商品行。元参照・固定額不整合時、現マスタや0で補わない。#60の共通/EC四可否・適用版も固定版に保持。名称や版は現マスタで再評価しない。
- 新規列を直ちに要求しない。既存Checkoutが注文履歴の照会期間中に保持できるかが未決。保持期限が合わないなら成立TXで見積と4可否/版をOrder側に不変snapshotとして残す最小案を別途決める。配送PIIの終端消去は維持。
- 元Checkout行ID・出荷商品行IDは同注文の参照のみ。他resourceへの権限追加なし。出荷処理の監査者や内部キー・原価・他会員・配送PIIの追加公開なし。BFFは表示整形のみ。

**後続確認事項：固定見積を参照し、確定税等を別名で返す項目表でよいか。** A確定後、上記に必要な正本OAS/API例・UC/ERDだけ反映する。最終OASは確定前後のnull相関を拘束し、固定額・同注文への参照・合計をDomain/Application不変条件で保証する。実装・正本変更なし。
