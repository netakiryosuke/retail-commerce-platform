# 一括一時引当

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /inventory-reservations` |
| Audience | `inventory-api` |
| 必要権限 | `ec.inventory.reserve` |

## 概要

EC M2M。1SKUでも不足なら全失敗、15分。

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
| `checkoutId` | 文字列 | 必須、uuid | EC Checkout ID |
| `lines` | InventoryLine[] | 必須、最小1件、最大100件 |  |

#### リクエスト例

```json
{
  "checkoutId": "33333333-3333-4333-8333-333333333333",
  "lines": [
    {
      "skuId": "11111111-1111-4111-8111-111111111111",
      "quantity": 2
    }
  ]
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
| `id` | 文字列 | 必須、uuid | 予約ID |
| `checkoutId` | 文字列 | 必須、uuid | EC Checkout ID |
| `orderId` | 文字列 / null | 必須 |  |
| `state` | 文字列 | 必須、`HELD` / `COMMITTED` / `RELEASED` / `SHIPPED` / `EXPIRED` | 評価済み状態 |
| `lines` | InventoryLine[] | 必須、最小1件、最大100件 |  |
| `createdAt` | 文字列 | 必須、date-time | 初回確保時刻 |
| `expiresAt` | 文字列 | 必須、date-time | 一時引当期限（正式引当では適用外） |
| `evaluatedAt` | 文字列 | 必須、date-time | 評価時刻 |
| `version` | 整数 | 必須、最小0 | 状態版 |
| `releaseReason` | 文字列 / null | 必須 |  |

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
  "id": "22222222-2222-4222-8222-222222222222",
  "checkoutId": "33333333-3333-4333-8333-333333333333",
  "orderId": null,
  "state": "HELD",
  "lines": [
    {
      "skuId": "11111111-1111-4111-8111-111111111111",
      "quantity": 2
    }
  ],
  "createdAt": "2026-12-30T10:00:00Z",
  "expiresAt": "2026-12-30T10:15:00Z",
  "evaluatedAt": "2026-12-30T10:00:00Z",
  "version": 1,
  "releaseReason": null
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
      "skuId": "11111111-1111-4111-8111-111111111111",
      "requested": 2,
      "available": 1
    }
  ]
}
```

[OpenAPI](../inventory.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../INVENTORY_API_ERD_USECASES.md)
