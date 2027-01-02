# Checkout API レスポンス設計（#250／A）

**PL（Dot）・POレビュー候補。** [#450の合意](https://github.com/netakiryosuke/retail-commerce-platform/pull/450#issuecomment-8308264766)と[税の確認](https://github.com/netakiryosuke/retail-commerce-platform/pull/450#issuecomment-8308318334)を受け、既存Checkoutのレスポンスだけを具体化する。基準 main `c952c1e9`、[現行API](api/ec.openapi.json)、[UC](EC_API_ERD_USECASES.md)、[ERD](EC_PHYSICAL_ERD.md)。

| API | UC・既存ApplicationServiceメソッド | 成功応答 |
|---|---|---|
| POST /checkouts | UC37 Checkout開始・start | Checkout（201/202） |
| GET /checkouts/{checkoutId} | UC38 Checkout照会・lookup | Checkout（200） |
| PATCH /checkouts/{checkoutId} | UC39 入力更新・update／UC40 取消・cancel | Checkout（200/202） |

Request、URI、権限 customer.checkout、状態、版、冪等キー・If-Matchなどは変更しない。

## レスポンスの差分

Checkoutの既存 id/state/expiresAt/quoteVersion/lines/deliveryDestination/amounts/version/orderId を維持する。Checkoutは見積resourceなので金額を別オブジェクトに再分割しない。

| 部分 | 変更 |
|---|---|
| lines | name → **skuName**、priceVersion → **priceVersionId**、taxRateBps → **quoteTaxRateBps**。 |
| lines | checkoutId、commonCategoryId/categoryName、priceYen/priceType、taxVersionId、pointRuleVersion、netAmount、estimatedEarnedPoints を追加。 |
| lines | commonPointEarnAllowed/commonPointRedeemAllowed/ecPointEarnAllowed/ecPointRedeemAllowed を追加し、既存 pointEarnAllowed/pointRedeemAllowed は各AND。会員の利用資格とは別。 |
| lines | lineId/skuId/quantity/grossAmount/usedPoints/chargeAmount/taxAmount を維持。usedPointsは配賦値引と等価のため同義欄は新設しない。 |
| amounts | grossAmount/pointDiscountAmount/shippingAmount/chargeAmount/taxAmount/netAmount を維持、earnedPoints → estimatedEarnedPoints。税と税抜は送料込み、付与は商品のみ。 |

技術的な元カートの参照/比較版や内部キー・原価は非公開。SKU名称・分類、価格・税・4可否・各版は同じ固定見積に属し、欠損/鮮度異常/不一致では新規見積を成立させない（現在マスタ/許可デフォルトで補わない）。照会時に現マスタから再算出しない。

## 例（変更点のみ抜粋）

外税100円・見積税率8%・送料0・使用pt0。共通利用可、EC利用不可なので最終利用不可。

```json
{
  "state": "OPEN",
  "quoteVersion": 1,
  "lines": [{
    "skuName": "デモ商品", "priceYen": 100, "priceType": "EXCLUSIVE",
    "quoteTaxRateBps": 800, "commonPointRedeemAllowed": true,
    "ecPointRedeemAllowed": false, "pointRedeemAllowed": false,
    "grossAmount": 108, "usedPoints": 0, "chargeAmount": 108,
    "taxAmount": 8, "netAmount": 100, "estimatedEarnedPoints": 1
  }],
  "amounts": {
    "grossAmount": 108, "pointDiscountAmount": 0, "shippingAmount": 0,
    "chargeAmount": 108, "taxAmount": 8, "netAmount": 100, "estimatedEarnedPoints": 1
  }
}
```

見積未確定時（例：REQUESTING）は選択済みlinesのcheckoutId/lineId/skuId/quantityを返し、残りの見積属性と親quoteVersion/amountsはnull。見積ありなら全項目必須値。OPEN/PROCESSING/FINALIZING/COMPLETEDは見積あり。空配列/見積の部分欠損/0で未確定を表現することは禁止。

## 最小ERD差分

checkout_linesにcommon_category_id UUID、category_name/sku_name VARCHAR(200) の固定snapshotを追加する候補。その他は既存列を利用。見積前の選択情報と未確定列の永続化方式は実装設計時に決める（新規集約/テーブルはここで要求しない）。

**確認事項：このレスポンス項目・命名・見積未確定時の表現でよいか。** PO承認後、正本API/OAS・該当UC/ERDへ同期。OASは既存形式の一つのLine schemaとnullable項目を基本とし、見積の有無/状態/明細の相関を最小条件で拘束する。金額合計・AND・所有者一致はDomain/Applicationの不変条件。実装・正本変更なし。
