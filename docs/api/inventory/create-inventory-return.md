# 再販可能返品入庫

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /inventory-returns` |
| Audience | `inventory-api` |
| 必要権限 | `ec.inventory.return` |

## 概要

受領・検品・再販可能数量のみ。元出荷と累積数量上限を照合。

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
| `returnId` | 文字列 | 必須、uuid | EC返品ID |
| `originalShipmentId` | 文字列 | 必須、uuid | 元出荷ID |
| `lines` | InventoryLine[] | 必須、最小1件、最大100件 |  |

#### リクエスト例

```json
{
  "returnId": "55555555-5555-4555-8555-555555555555",
  "originalShipmentId": "44444444-4444-4444-8444-444444444444",
  "lines": [
    {
      "skuId": "11111111-1111-4111-8111-111111111111",
      "quantity": 1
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
| `returnId` | 文字列 | 必須、uuid | EC返品ID |
| `originalShipmentId` | 文字列 | 必須、uuid | 元出荷ID |
| `lines` | InventoryLine[] | 必須、最小1件、最大100件 |  |
| `receivedAt` | 文字列 | 必須、date-time | 再販可入庫確定時刻 |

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
  "returnId": "55555555-5555-4555-8555-555555555555",
  "originalShipmentId": "44444444-4444-4444-8444-444444444444",
  "lines": [
    {
      "skuId": "11111111-1111-4111-8111-111111111111",
      "quantity": 1
    }
  ],
  "receivedAt": "2026-12-30T10:00:00Z"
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
