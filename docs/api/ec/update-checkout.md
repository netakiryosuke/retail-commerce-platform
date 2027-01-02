# Checkout入力更新・Checkout取消

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /checkouts/{checkoutId}` |
| Audience | `ec-api` |
| 必要権限 | `customer.checkout`（対象・actor権限を追加確認） |
| UC | 39 / 40 |

## 概要

配送先/選択ポイントによる再見積もり。状態別取消は別UC。 未成立で補償を永続化、カートに戻る。成立後はOrder取消。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| If-Match | 文字列 | 必須 | 対象の強いETag（作成された子取引では親Checkout/Order版） |
| Content-Type | 文字列 | 必須、application/merge-patch+json | 形式 |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `checkoutId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

#### CheckoutUpdate

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `deliveryDestination` | DeliveryDestination | 任意 | DeliveryDestination |
| `requestedPoints` | 整数 | 任意、最小0 | 使用希望pt |

#### CheckoutCancel

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `state` | 固定値 | 必須、`CANCELLED` | 未成立取消要求 |

#### リクエスト例

```json
{
  "requestedPoints": 100
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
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

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 200 | 成功 |
| 202 | 操作受付・結果確認中 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし・開示不可 |
| 409 | 状態・不足・冪等競合 |
| 412 | 版の不一致 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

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
      "ecPointRedeemAllowed": true,
      "pointEarnAllowed": true,
      "pointRedeemAllowed": true,
      "grossAmount": 1000,
      "usedPoints": 100,
      "chargeAmount": 900,
      "taxAmount": 82,
      "netAmount": 818,
      "estimatedEarnedPoints": 8
    }
  ],
  "deliveryDestination": {
    "recipientName": "デモ 太郎",
    "postalCode": "0000000",
    "prefecture": "デモ県",
    "city": "デモ市",
    "addressLine1": "サンプル1",
    "addressLine2": null,
    "phone": "00000000000"
  },
  "amounts": {
    "grossAmount": 1000,
    "pointDiscountAmount": 100,
    "shippingAmount": 300,
    "chargeAmount": 1200,
    "taxAmount": 109,
    "netAmount": 1091,
    "estimatedEarnedPoints": 8
  },
  "version": 2,
  "orderId": null
}
```

### エラー例

Content-Type: `application/problem+json`（[共通エラー契約](../PROBLEM_DETAILS.md)）

```json
{
  "type": "about:blank",
  "title": "Forbidden",
  "status": 403,
  "detail": "The requested operation is not permitted.",
  "instance": "urn:uuid:18bdaab1-e51a-4e4a-b1d0-95a3004a7b7e",
  "code": "FORBIDDEN",
  "correlationId": "example-001"
}
```

[OpenAPI](../ec.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../EC_API_ERD_USECASES.md)
