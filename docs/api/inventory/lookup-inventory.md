# 在庫照会

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /inventories/{skuId}` |
| Audience | `inventory-api` |
| 必要権限 | `inventory.read` |

## 概要

スタッフ専用。有効引当を評価し在庫版を返す。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `skuId` | 文字列 | 必須、uuid | 対象ID |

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
| `skuId` | 文字列 | 必須、uuid | 商品SKU ID |
| `onHand` | 整数 | 必須、最小0 | 実在庫 |
| `effectiveReserved` | 整数 | 必須、最小0 | 有効引当合計 |
| `available` | 整数 | 必須、最小0 | 販売可能数 |
| `version` | 整数 | 必須、最小0 | 在庫版 |
| `updatedAt` | 文字列 | 必須、date-time | 在庫残高の最終更新時刻 |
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
{
  "skuId": "11111111-1111-4111-8111-111111111111",
  "onHand": 10,
  "effectiveReserved": 2,
  "available": 8,
  "version": 1,
  "updatedAt": "2026-12-30T09:59:00Z",
  "evaluatedAt": "2026-12-30T10:00:00Z"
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
