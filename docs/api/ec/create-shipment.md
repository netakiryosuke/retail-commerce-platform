# 出荷確定操作

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /shipments` |
| Audience | `ec-api` |
| 必要権限 | `order.ship`（対象・actor権限を追加確認） |
| UC | 48 |

## 概要

固定顧客総額、税・capture/在庫確保、Outbox一括。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| If-Match | 文字列 | 必須 | 対象の強いETag（作成された子取引では親Checkout/Order版） |
| Verified-Case-Ref | 文字列 | 条件付き | 退会済み/例外窓口の本人確認済みケース |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `orderId` | 文字列 | 必須、uuid | 出荷対象注文ID |

#### リクエスト例

```json
{
  "orderId": "77777777-7777-4777-8777-777777777777"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/shipments/{shipmentId} |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `orderId` | 文字列 | 必須、uuid | 注文ID |
| `state` | 文字列 | 必須、`PENDING` / `CONFIRMED` / `PAYMENT_ATTENTION` | 出荷取引状態 |
| `shippedAt` | 文字列 / null | 必須 |  |
| `amounts` | オブジェクト | 必須 |  |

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
  "id": "88888888-8888-4888-8888-888888888888",
  "orderId": "77777777-7777-4777-8777-777777777777",
  "state": "PENDING",
  "shippedAt": null,
  "amounts": {
    "grossAmount": 1000,
    "pointDiscountAmount": 100,
    "shippingAmount": 300,
    "chargeAmount": 1200,
    "taxAmount": 109,
    "netAmount": 1091,
    "earnedPoints": 8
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
