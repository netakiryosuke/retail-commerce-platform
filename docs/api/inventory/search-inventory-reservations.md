# 引当検索

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /inventory-reservations` |
| Audience | `inventory-api` |
| 必要権限 | `ec.inventory.reservation.read` |

## 概要

EC M2M。応答喪失時の検索、最大1件。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

なし

### QueryParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `checkoutId` | 文字列 | 必須、uuid | Checkout ID |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

配列（各要素は下記）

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
| 200 | 成功 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

```json
[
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
]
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
