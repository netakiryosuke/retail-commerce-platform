# SKU在庫登録

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /inventories` |
| Audience | `inventory-api` |
| 必要権限 | `inventory.adjust` |

## 概要

スタッフMFA。正規SKU存在を用途限定商品APIで確認し、初期残高0。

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
| `skuId` | 文字列 | 必須、uuid | 登録対象SKU ID |
| `productId` | 文字列 | 必須、uuid | SKU所属商品ID（所属確認用） |

残高・有効引当・版・時刻はサーバーで確定する。`productId` は所属照合専用のため完成済み Inventory とは異なる入力とする。

#### リクエスト例

```json
{
  "skuId": "11111111-1111-4111-8111-111111111111",
  "productId": "22222222-2222-4222-8222-222222222222"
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
  "skuId": "11111111-1111-4111-8111-111111111111",
  "onHand": 0,
  "effectiveReserved": 0,
  "available": 0,
  "version": 0,
  "updatedAt": "2026-12-30T10:00:00Z",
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
