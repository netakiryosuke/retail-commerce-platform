# SKU廃止

| 項目 | 内容 |
| --- | --- |
| サブシステム | 商品マスタ基盤（product-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `DELETE /products/{productId}/skus/{skuId}` |
| Audience | `product-api` |
| 必要権限 | `product.write` |

## 概要

SKUを論理削除。稼働商品最後の有効SKUは409。親集約ロックとSKU版。

閉域API。ApplicationServiceのMethod Securityで対象・操作を認可。顧客ブラウザは直接接続せず、ECの販売情報・実在庫は別基盤。 [商品詳細設計](../../PRODUCT_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別検証済みトークン |
| 2 | `If-Match` | 文字列 | 必須、`^"[0-9]+"$` | 対象リソースの強いETag |
| 3 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 操作/主体ごとのキー。同じキー別入力は409。 |
| 4 | `X-Reason-Code` | 文字列 | 必須、最小1文字、最大64文字 | 操作理由コード（PII不可） |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `productId` | 文字列 | 必須、uuid | 対象リソースの内部ID |
| 2 | `skuId` | 文字列 | 必須、uuid | 対象リソースの内部ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

なし

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `204` | 廃止完了 |
| `400` | JSON構文/クエリ形式不正 |
| `401` | 認証不能 |
| `403` | 権限・用途不許可 |
| `404` | 対象なしまたは開示不可 |
| `409` | 状態・期間重複・参照・冪等キー競合 |
| `412` | ETag不一致 |
| `422` | 入力・業務不変条件違反 |
| `429` | 制限超過 |
| `503` | 依存障害 |

### 204 No Content

レスポンスボディなし。

### 403 Forbidden（エラー例）

Content-Type: `application/problem+json`（[共通エラー契約](../PROBLEM_DETAILS.md)）

```json
{
  "type": "about:blank",
  "title": "Forbidden",
  "status": 403,
  "detail": "The requested operation is not permitted.",
  "instance": "urn:uuid:18bdaab1-e51a-4e4a-b1d0-95a3004a7b7e",
  "code": "FORBIDDEN",
  "correlationId": "request-example-001"
}
```

エラーコード名は設計候補。認可されない原価/機微情報は応答・ログに含めない。

[OpenAPI定義書](../product.openapi.json) ／ [商品マスタAPI一覧](README.md)
