# 出荷準備開始・注文取消・配送完了記録

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /orders/{orderId}` |
| Audience | `ec-api` |
| 必要権限 | `order.transition`（対象・actor権限を追加確認） |
| UC | 46 / 47 / 68 |

## 概要

スタッフ権限、本人取消と排他。 本人、準備前のみ。補償確定まで取消処理中。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| If-Match | 文字列 | 必須 | 対象の強いETag（作成された子取引では親Checkout/Order版） |
| Verified-Case-Ref | 文字列 | 条件付き | 退会済み/例外窓口の本人確認済みケース |
| Content-Type | 文字列 | 必須、application/merge-patch+json | 形式 |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `orderId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

#### object

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `state` | 固定値 | 必須、`PREPARING` | 出荷準備開始 |

#### object

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `state` | 固定値 | 必須、`CANCELLED` | 本人取消要求 |

#### 配送完了（スタッフ）

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `state` | 固定値 | 必須、`DELIVERED` | 管理者確認後の配送完了記録 |

スタッフのPREPARINGはstaff.order.prepare、DELIVEREDはstaff.order.delivery.confirm、本人CANCELLEDはcustomer.order.cancelを追加確認。

#### リクエスト例

```json
{
  "state": "PREPARING"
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
| `orderNumber` | 文字列 | 必須 | 注文番号 |
| `state` | 文字列 | 必須、`ACCEPTED` / `CANCEL_PENDING` / `CANCELLED` / `PREPARING` / `SHIPPING_PENDING` / `PAYMENT_ATTENTION` / `SHIPPED` / `DELIVERED` | 注文状態 |
| `acceptedAt` | 文字列 | 必須、date-time | 成立時刻 |
| `shippedAt` | 文字列 / null | 必須 |  |
| `lines` | OrderLine[] | 必須、最小1件、最大100件 | 注文明細ID lineId と、確定後のShipment PRODUCT明細ID shipmentLineId（未確定null）。 |
| `amounts` | オブジェクト | 必須 |  |
| `version` | 整数 | 必須、最小0 | 状態版 |
| `deliveryDestination` | DeliveryDestination / null | 任意 |  |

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
  "id": "77777777-7777-4777-8777-777777777777",
  "orderNumber": "DEMO-001",
  "state": "PREPARING",
  "acceptedAt": "2026-12-30T10:00:00Z",
  "shippedAt": null,
  "lines": [
    {
      "lineId": "44444444-4444-4444-8444-444444444444",
      "skuId": "22222222-2222-4222-8222-222222222222",
      "name": "デモ商品",
      "quantity": 1,
      "grossAmount": 1000,
      "usedPoints": 100,
      "chargeAmount": 900,
      "taxAmount": 81,
      "taxRateBps": 1000,
      "priceVersion": "55555555-5555-4555-8555-555555555555",
      "pointEarnAllowed": true,
      "pointRedeemAllowed": true,
      "shipmentLineId": null
    }
  ],
  "amounts": {
    "grossAmount": 1000,
    "pointDiscountAmount": 100,
    "shippingAmount": 300,
    "chargeAmount": 1200,
    "taxAmount": 109,
    "netAmount": 1091,
    "earnedPoints": 8
  },
  "version": 2,
  "deliveryDestination": {
    "recipientName": "デモ 太郎",
    "postalCode": "0000000",
    "prefecture": "デモ県",
    "city": "デモ市",
    "addressLine1": "サンプル1",
    "addressLine2": null,
    "phone": "00000000000"
  }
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
