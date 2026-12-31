# SKU原価版更新

| 項目 | 内容 |
| --- | --- |
| サブシステム | 商品マスタ基盤（product-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /sku-costs/{costId}` |
| Audience | `product-api` |
| 必要権限 | `product.cost.write` |

## 概要

将来未適用版のみ更新、現行/過去版不変、重複拒否。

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
| 1 | `costId` | 文字列 | 必須、uuid | 対象リソースの内部ID |

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `unitCostYen` | 整数 | 任意、int64、0以上、9007199254740991以下 | 税抜原価（整数円） |
| 2 | `effectiveFrom` | 文字列 | 任意、date-time | 適用開始（含む） |
| 3 | `effectiveTo` | 文字列 / null | 任意 | 適用終了（含まない、nullはOPEN） |

#### リクエスト例

```json
{
  "unitCostYen": 600,
  "effectiveFrom": "2027-01-01T00:00:00Z",
  "effectiveTo": null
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
| 2 | `version` | 整数 | リソース版、必須、int64、0以上 |
| 3 | `updatedAt` | 文字列 | サーバー更新時刻、必須、date-time |
| 4 | `skuId` | 文字列 | SKUの内部ID、必須、uuid |
| 5 | `unitCostYen` | 整数 | 税抜原価（整数円）、必須、int64、0以上、9007199254740991以下 |
| 6 | `effectiveFrom` | 文字列 | 適用開始（含む）、必須、date-time |
| 7 | `effectiveTo` | 文字列 / null | 適用終了（含まない、nullはOPEN）、必須 |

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
  "version": 1,
  "updatedAt": "2026-12-30T10:00:00Z",
  "skuId": "55555555-5555-4555-8555-555555555555",
  "unitCostYen": 600,
  "effectiveFrom": "2027-01-01T00:00:00Z",
  "effectiveTo": null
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
