# 出荷結果照会

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /inventory-shipments/{shipmentId}` |
| Audience | `inventory-api` |
| 必要権限 | `ec.inventory.ship.read` |

## 概要

EC M2M。応答喪失時の出荷結果照会。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `shipmentId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `shipmentId` | 文字列 | 必須、uuid | EC出荷ID |
| `reservationId` | 文字列 | 必須、uuid | 正式引当ID |
| `orderId` | 文字列 | 必須、uuid | 注文ID |
| `lines` | InventoryLine[] | 必須、最小1件、最大100件 |  |
| `shippedAt` | 文字列 | 必須、date-time | 在庫出荷取引時刻 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 200 | 成功 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

```json
{
  "shipmentId": "44444444-4444-4444-8444-444444444444",
  "reservationId": "22222222-2222-4222-8222-222222222222",
  "orderId": "66666666-6666-4666-8666-666666666666",
  "lines": [
    {
      "skuId": "11111111-1111-4111-8111-111111111111",
      "quantity": 2
    }
  ],
  "shippedAt": "2026-12-30T10:00:00Z"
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

[OpenAPI](../inventory.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../INVENTORY_API_ERD_USECASES.md)
