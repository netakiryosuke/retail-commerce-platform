# EC価格版登録

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /ec-products/{productId}/skus/{skuId}/prices` |
| Audience | `ec-api` |
| 必要権限 | `catalog.price.write`（対象・actor権限を追加確認） |
| UC | 10 |

## 概要

価格種別・開始/終了、期間非重複、将来予約。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `productId` | 文字列 | 必須、uuid | 対象ID |
| `skuId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `amount` | 整数 | 必須、最小0 | 価格円 |
| `priceType` | 文字列 | 必須、`INCLUSIVE` / `EXCLUSIVE` | 価格種別 |
| `effectiveFrom` | 文字列 | 必須、date-time | 適用開始 |
| `effectiveTo` | 文字列 / null | 必須 |  |

#### リクエスト例

```json
{
  "amount": 1000,
  "priceType": "INCLUSIVE",
  "effectiveFrom": "2026-12-30T10:00:00Z",
  "effectiveTo": null
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/ec-products/{productId}/skus/{skuId}/prices/{priceId} |
| ETag | 文字列 | 対象版の強いETag、子明細更新は親版を照合 |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `productId` | 文字列 | 必須、uuid | EC商品ID |
| `skuId` | 文字列 | 必須、uuid | SKU ID |
| `amount` | 整数 | 必須、最小0 | 価格円 |
| `priceType` | 文字列 | 必須、`INCLUSIVE` / `EXCLUSIVE` | 価格種別 |
| `effectiveFrom` | 文字列 | 必須、date-time | 適用開始 |
| `effectiveTo` | 文字列 / null | 必須 |  |
| `version` | 整数 | 必須、最小0 | 状態版 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 201 | 作成 |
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
  "id": "55555555-5555-4555-8555-555555555555",
  "productId": "11111111-1111-4111-8111-111111111111",
  "skuId": "22222222-2222-4222-8222-222222222222",
  "amount": 1000,
  "priceType": "INCLUSIVE",
  "effectiveFrom": "2026-12-30T10:00:00Z",
  "effectiveTo": null,
  "version": 1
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
