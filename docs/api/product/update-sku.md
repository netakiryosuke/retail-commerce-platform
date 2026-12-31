# SKU更新

| 項目 | 内容 |
| --- | --- |
| サブシステム | 商品マスタ基盤（product-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /products/{productId}/skus/{skuId}` |
| Audience | `product-api` |
| 必要権限 | `product.write` |

## 概要

所属・SKU If-Match・親状態を確認。税分類・標準価格・ポイント制約等の許可項目だけMerge Patch。親Product版も更新。

閉域API。ApplicationServiceのMethod Securityで対象・操作を認可。顧客ブラウザは直接接続せず、ECの販売情報・実在庫は別基盤。 [商品詳細設計](../../PRODUCT_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別検証済みトークン |
| 2 | `If-Match` | 文字列 | 必須、`^"[0-9]+"$` | 対象リソースの強いETag |
| 3 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 操作/主体ごとのキー。同じキー別入力は409。 |
| 4 | `X-Reason-Code` | 文字列 | 必須、最小1文字、最大64文字 | 操作理由コード（PII不可） |
| 5 | `Content-Type` | 文字列 | 必須、application/merge-patch+json | リクエスト形式 |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `productId` | 文字列 | 必須、uuid | 対象リソースの内部ID |
| 2 | `skuId` | 文字列 | 必須、uuid | 対象リソースの内部ID |

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `jan` | 文字列 / null | 任意、`^(?:[0-9]{8}\|[0-9]{13})$` | JAN（任意） |
| 2 | `color` | 文字列 / null | 任意 | 色（任意） |
| 3 | `size` | 文字列 / null | 任意 | サイズ（任意） |
| 4 | `taxClassificationId` | 文字列 | 任意、uuid | 税分類ID |
| 5 | `standardPriceYen` | 整数 | 任意、int64、0以上、9007199254740991以下 | 標準価格（整数円） |
| 6 | `standardPriceType` | 文字列 | 任意、`INCLUSIVE` / `EXCLUSIVE` | 内税／外税 |
| 7 | `pointEarnAllowed` | 真偽値 | 任意 | 共通契約上ポイント付与可 |
| 8 | `pointRedeemAllowed` | 真偽値 | 任意 | 共通契約上ポイント利用可 |

#### リクエスト例

```json
{
  "jan": null,
  "color": null,
  "size": null,
  "taxClassificationId": "44444444-4444-4444-8444-444444444444",
  "standardPriceYen": 1000,
  "standardPriceType": "INCLUSIVE",
  "pointEarnAllowed": true,
  "pointRedeemAllowed": true
}
```

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `ETag` | 文字列 | 対象リソースの強いETag、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `id` | 文字列 | サーバー生成内部ID、必須、uuid |
| 2 | `productId` | 文字列 | 所属Productの不変内部ID、必須、uuid（pathのproductIdと一致） |
| 3 | `version` | 整数 | リソース版、必須、int64、0以上 |
| 4 | `updatedAt` | 文字列 | サーバー更新時刻、必須、date-time |
| 5 | `code` | 文字列 | 業務コード（不変）、必須、最小1文字、最大64文字 |
| 6 | `jan` | 文字列 / null | JAN（任意）、必須、`^(?:[0-9]{8}\|[0-9]{13})$` |
| 7 | `color` | 文字列 / null | 色（任意）、必須 |
| 8 | `size` | 文字列 / null | サイズ（任意）、必須 |
| 9 | `taxClassificationId` | 文字列 | 税分類ID、必須、uuid |
| 10 | `standardPriceYen` | 整数 | 標準価格（整数円）、必須、int64、0以上、9007199254740991以下 |
| 11 | `standardPriceType` | 文字列 | 内税／外税、必須、`INCLUSIVE` / `EXCLUSIVE` |
| 12 | `pointEarnAllowed` | 真偽値 | 共通契約上ポイント付与可、必須 |
| 13 | `pointRedeemAllowed` | 真偽値 | 共通契約上ポイント利用可、必須 |
| 14 | `status` | 文字列 | 状態、必須、`ACTIVE` / `RETIRED` |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 成功 |
| `400` | JSON構文/クエリ形式不正 |
| `401` | 認証不能 |
| `403` | 権限・用途不許可 |
| `404` | 対象なしまたは開示不可 |
| `409` | 状態・期間重複・参照・冪等キー競合 |
| `412` | ETag不一致 |
| `422` | 入力・業務不変条件違反 |
| `429` | 制限超過 |
| `503` | 依存障害 |

### 200 OK

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "productId": "77777777-7777-4777-8777-777777777777",
  "version": 1,
  "updatedAt": "2026-12-30T10:00:00Z",
  "code": "SAMPLE-001",
  "jan": null,
  "color": null,
  "size": null,
  "taxClassificationId": "44444444-4444-4444-8444-444444444444",
  "standardPriceYen": 1000,
  "standardPriceType": "INCLUSIVE",
  "pointEarnAllowed": true,
  "pointRedeemAllowed": true,
  "status": "ACTIVE"
}
```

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
