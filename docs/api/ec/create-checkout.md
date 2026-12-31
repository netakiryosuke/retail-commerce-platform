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
| `quoteVersion` | 整数 | 必須、最小0 | 状態版 |
| `lines` | CheckoutLine[] | 必須、最小1件、最大100件 |  |
| `deliveryDestination` | DeliveryDestination / null | 必須 | 終端（COMPLETED/EXPIRED/CANCELLED）は必ずnull。 |
| `amounts` | オブジェクト | 必須 |  |
| `version` | 整数 | 必須、最小0 | 状態版 |
| `orderId` | 文字列 / null | 必須 |  |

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
      "lineId": "44444444-4444-4444-8444-444444444444",
      "skuId": "22222222-2222-4222-8222-222222222222",
      "name": "デモ商品",
      "quantity": 1,
      "grossAmount": 1000,
      "usedPoints": 0,
      "chargeAmount": 1000,
      "taxAmount": 91,
      "taxRateBps": 1000,
      "priceVersion": "55555555-5555-4555-8555-555555555555",
      "pointEarnAllowed": true,
      "pointRedeemAllowed": true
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
    "earnedPoints": 9
  },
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
