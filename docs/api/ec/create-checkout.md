# Checkout開始

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /checkouts` |
| Audience | `ec-api` |
| 必要権限 | `customer.checkout`（対象・actor権限を追加確認） |
| UC | 37 |

## 概要

本人資格・購入受付・固定明細、全SKU同期引当。未知は確認中。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `cartId` | 文字列 | 必須、uuid | カートID |
| `skuIds` | 文字列[] | 必須、最小1件、最大100件 |  |

#### リクエスト例

```json
{
  "cartId": "11111111-1111-4111-8111-111111111111",
  "skuIds": [
    "22222222-2222-4222-8222-222222222222"
  ]
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/checkouts/{checkoutId} |
| ETag | 文字列 | 対象版の強いETag、子明細更新は親版を照合 |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `state` | 文字列 | 必須、`REQUESTING` / `OPEN` / `PROCESSING` / `FINALIZING` / `COMPLETED` / `EXPIRED` / `CANCELLED` | 購入受付状態 |
| `expiresAt` | 文字列 / null | 必須 |  |
| `quoteVersion` | 整数 / null | 必須、最小0 | 固定見積版、未確定null |
| `lines` | CheckoutLine[] | 必須、最小1件、最大100件 | 選択明細（[共通レスポンス項目](create-checkout.md#checkoutlineamounts)） |
| `deliveryDestination` | DeliveryDestination / null | 必須 | 終端（COMPLETED/EXPIRED/CANCELLED）は必ずnull。 |
| `amounts` | オブジェクト / null | 必須 | 固定見積総額、未確定null（[共通レスポンス項目](create-checkout.md#checkoutlineamounts)） |
| `version` | 整数 | 必須、最小0 | 状態版 |
| `orderId` | 文字列 / null | 必須 |  |

#### CheckoutLine・amounts

全属性は必須。見積未確定（例：REQUESTING）では選択明細のcheckoutId/lineId/skuId/quantityのみ値を返し、他の明細属性・親quoteVersion/amountsはnull。見積ありでは全見積属性に値が必要。OPEN/PROCESSING/FINALIZING/COMPLETEDは見積あり。0・空配列・一部欠損で未確定を表さない。親IDと明細のcheckoutIdは一致。

| CheckoutLine項目名 | 型 | 説明 |
|---|---|---|
| `checkoutId` | 文字列（uuid） | 所属Checkout ID（親idと一致） |
| `lineId` | 文字列（uuid） | 明細ID |
| `skuId` | 文字列（uuid） | SKU ID |
| `quantity` | 整数 | 数量 |
| `skuName` | 文字列 / null | 固定見積SKU名称 |
| `commonCategoryId` | 文字列（uuid） / null | 固定見積共通分類ID |
| `categoryName` | 文字列 / null | 固定見積共通分類名称 |
| `priceYen` | 整数 / null | 採用販売単価（円） |
| `priceType` | 文字列 / null | 採用価格税区分（INCLUSIVE / EXCLUSIVE） |
| `priceVersionId` | 文字列（uuid） / null | 採用価格版ID |
| `taxVersionId` | 文字列（uuid） / null | 採用税率版ID |
| `pointRuleVersion` | 文字列 / null | 採用ポイント付与ルール版コード |
| `quoteTaxRateBps` | 整数 / null | 見積税率basis points |
| `commonPointEarnAllowed` | 真偽値 / null | 共通付与可 |
| `commonPointRedeemAllowed` | 真偽値 / null | 共通利用可 |
| `ecPointEarnAllowed` | 真偽値 / null | EC付与可 |
| `ecPointRedeemAllowed` | 真偽値 / null | EC利用可 |
| `pointEarnAllowed` | 真偽値 / null | 共通付与可 AND EC付与可（会員資格とは別） |
| `pointRedeemAllowed` | 真偽値 / null | 共通利用可 AND EC利用可（会員資格とは別） |
| `grossAmount` | 整数 / null | 税込商品額 |
| `usedPoints` | 整数 / null | ポイント値引配賦 |
| `chargeAmount` | 整数 / null | 値引後税込額 |
| `taxAmount` | 整数 / null | 見積税額 |
| `netAmount` | 整数 / null | 値引後見積税抜額 |
| `estimatedEarnedPoints` | 整数 / null | 商品付与見込pt |

| amounts項目名 | 型 | 説明 |
|---|---|---|
| `grossAmount` | 整数 | 税込商品総額 |
| `pointDiscountAmount` | 整数 | 商品ポイント値引額 |
| `shippingAmount` | 整数 | 税込送料 |
| `chargeAmount` | 整数 | 顧客請求総額 |
| `taxAmount` | 整数 | 送料を含む見積税額 |
| `netAmount` | 整数 | 送料を含む値引後見積税抜額 |
| `estimatedEarnedPoints` | 整数 | 商品付与見込pt（送料対象外） |

SKU名称・分類、単価・税・4可否・各版は同じ固定見積に属する。欠損/鮮度異常/不一致では新規見積を成立させず、照会時は現在マスタや許可デフォルトで補完・再算出しない。商品値引・税率別配賦・送料・ポイント計算は既存[#16](../../ORDER_PAYMENT_SHIPMENT.md)/[#17](../../POINT_LIFECYCLE.md)。

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 201 | 作成 |
| 202 | 操作受付・結果確認中 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし・開示不可 |
| 409 | 状態・不足・冪等競合 |
| 412 | 版の不一致 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 201 正常例

```json
{
  "id": "33333333-3333-4333-8333-333333333333",
  "state": "OPEN",
  "expiresAt": "2026-12-30T10:15:00Z",
  "quoteVersion": 1,
  "lines": [
    {
      "checkoutId": "33333333-3333-4333-8333-333333333333",
      "lineId": "44444444-4444-4444-8444-444444444444",
      "skuId": "22222222-2222-4222-8222-222222222222",
      "quantity": 1,
      "skuName": "デモ商品",
      "commonCategoryId": "66666666-6666-4666-8666-666666666666",
      "categoryName": "デモ分類",
      "priceYen": 1000,
      "priceType": "INCLUSIVE",
      "priceVersionId": "55555555-5555-4555-8555-555555555555",
      "taxVersionId": "77777777-7777-4777-8777-777777777777",
      "pointRuleVersion": "demo-v1",
      "quoteTaxRateBps": 1000,
      "commonPointEarnAllowed": true,
      "commonPointRedeemAllowed": true,
      "ecPointEarnAllowed": true,
      "ecPointRedeemAllowed": false,
      "pointEarnAllowed": true,
      "pointRedeemAllowed": false,
      "grossAmount": 1000,
      "usedPoints": 0,
      "chargeAmount": 1000,
      "taxAmount": 91,
      "netAmount": 909,
      "estimatedEarnedPoints": 9
    }
  ],
  "deliveryDestination": null,
  "amounts": {
    "grossAmount": 1000,
    "pointDiscountAmount": 0,
    "shippingAmount": 300,
    "chargeAmount": 1300,
    "taxAmount": 118,
    "netAmount": 1182,
    "estimatedEarnedPoints": 9
  },
  "version": 1,
  "orderId": null
}
```

### 202 確認中の見積未確定例

```json
{
  "id": "33333333-3333-4333-8333-333333333333",
  "state": "REQUESTING",
  "expiresAt": null,
  "quoteVersion": null,
  "lines": [
    {
      "checkoutId": "33333333-3333-4333-8333-333333333333",
      "lineId": "44444444-4444-4444-8444-444444444444",
      "skuId": "22222222-2222-4222-8222-222222222222",
      "quantity": 1,
      "skuName": null,
      "commonCategoryId": null,
      "categoryName": null,
      "priceYen": null,
      "priceType": null,
      "priceVersionId": null,
      "taxVersionId": null,
      "pointRuleVersion": null,
      "quoteTaxRateBps": null,
      "commonPointEarnAllowed": null,
      "commonPointRedeemAllowed": null,
      "ecPointEarnAllowed": null,
      "ecPointRedeemAllowed": null,
      "pointEarnAllowed": null,
      "pointRedeemAllowed": null,
      "grossAmount": null,
      "usedPoints": null,
      "chargeAmount": null,
      "taxAmount": null,
      "netAmount": null,
      "estimatedEarnedPoints": null
    }
  ],
  "deliveryDestination": null,
  "amounts": null,
  "version": 1,
  "orderId": null
}
```

### エラー例

Content-Type: `application/problem+json`（[共通エラー契約](../PROBLEM_DETAILS.md)）

```json
{
  "type": "https://github.com/netakiryosuke/retail-commerce-platform/blob/main/docs/api/PROBLEM_DETAILS.md#insufficient-stock",
  "title": "Insufficient stock",
  "status": 409,
  "detail": "The requested quantity is not available.",
  "instance": "urn:uuid:18bdaab1-e51a-4e4a-b1d0-95a3004a7b7e",
  "code": "INSUFFICIENT_STOCK",
  "correlationId": "example-001",
  "shortages": [
    {
      "skuId": "22222222-2222-4222-8222-222222222222",
      "requested": 2,
      "available": 1
    }
  ]
}
```

[OpenAPI](../ec.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../EC_API_ERD_USECASES.md)
