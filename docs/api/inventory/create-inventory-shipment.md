# 一括出荷

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /inventory-shipments` |
| Audience | `inventory-api` |
| 必要権限 | `ec.inventory.ship` |

## 概要

正式引当全SKUを一括出荷。実在庫減数と状態/出荷記録を同一TX。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須、16〜128文字 | 同一主体・操作、別入力409 |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `shipmentId` | 文字列 | 必須、uuid | EC出荷ID |
| `reservationId` | 文字列 | 必須、uuid | 正式引当ID |
| `orderId` | 文字列 | 必須、uuid | 候補/成立注文ID |

#### リクエスト例

```json
{
  "shipmentId": "44444444-4444-4444-8444-444444444444",
  "reservationId": "22222222-2222-4222-8222-222222222222",
  "orderId": "66666666-6666-4666-8666-666666666666"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成リソースURI、必須 |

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
| 201 | 作成 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし |
| 409 | 状態・不足・冪等競合 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 201 正常例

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
