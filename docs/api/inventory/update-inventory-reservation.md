# 正式引当・解放

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /inventory-reservations/{reservationId}` |
| Audience | `inventory-api` |
| 必要権限 | `ec.inventory.transition` |

## 概要

EC M2M。JSON Merge Patchで正式引当または解除。stateに応じ個別の用途権限（COMMITTED: `ec.inventory.commit`、RELEASED: `ec.inventory.release`）も必要。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須、16〜128文字 | 同一主体・操作、別入力409 |
| Content-Type | 文字列 | 必須、application/merge-patch+json | 形式 |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `reservationId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

#### InventoryReservationCommit

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `state` | 固定値 | 必須、`COMMITTED` | 正式引当 |
| `orderId` | 文字列 | 必須、uuid | EC候補注文ID |

#### InventoryReservationRelease

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `state` | 固定値 | 必須、`RELEASED` | 解除 |
| `reason` | 文字列 | 必須、`PRE_ORDER_COMPENSATION` / `ORDER_CANCELLED` | 解除理由 |
| `orderId` | 文字列 | 任意、uuid | 候補/成立注文ID |

#### リクエスト例

```json
{
  "state": "COMMITTED",
  "orderId": "66666666-6666-4666-8666-666666666666"
}
```

## レスポンス

### 正常系 ResponseHeader

なし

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
| 200 | 成功 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし |
| 409 | 状態・不足・冪等競合 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

```json
{
  "id": "22222222-2222-4222-8222-222222222222",
  "checkoutId": "33333333-3333-4333-8333-333333333333",
  "orderId": "66666666-6666-4666-8666-666666666666",
  "state": "COMMITTED",
  "lines": [
    {
      "skuId": "11111111-1111-4111-8111-111111111111",
      "quantity": 2
    }
  ],
  "createdAt": "2026-12-30T10:00:00Z",
  "expiresAt": "2026-12-30T10:15:00Z",
  "evaluatedAt": "2026-12-30T10:00:00Z",
  "version": 2,
  "releaseReason": null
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
