# 販売可能数検索

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /inventory-availabilities` |
| Audience | `inventory-api` |
| 必要権限 | `ec.inventory.read` |

## 概要

EC M2M。skuId繰返し1〜100、重複不可、未登録は0。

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
| `skuId` | 文字列[] | 必須、最小1件、最大100件 | undefined |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

配列（各要素は下記）

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `skuId` | 文字列 | 必須、uuid | 商品SKU ID |
| `available` | 整数 | 必須、最小0 | 販売可能数。未登録は0 |
| `evaluatedAt` | 文字列 | 必須、date-time | 評価時刻 |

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
    "skuId": "11111111-1111-4111-8111-111111111111",
    "available": 8,
    "evaluatedAt": "2026-12-30T10:00:00Z"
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
