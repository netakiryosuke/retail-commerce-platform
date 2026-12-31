# 税率版登録

| 項目 | 内容 |
| --- | --- |
| サブシステム | 商品マスタ基盤（product-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /tax-rates` |
| Audience | `product-api` |
| 必要権限 | `tax.rate.write` |

## 概要

新税率版を登録、重複拒否、先行OPENを同一TXで閉じる。税額は計算しない。

閉域API。ApplicationServiceのMethod Securityで対象・操作を認可。顧客ブラウザは直接接続せず、ECの販売情報・実在庫は別基盤。 [商品詳細設計](../../PRODUCT_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別検証済みトークン |
| 2 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 操作/主体ごとのキー。同じキー別入力は409。 |
| 3 | `X-Reason-Code` | 文字列 | 必須、最小1文字、最大64文字 | 操作理由コード（PII不可） |
| 4 | `Content-Type` | 文字列 | 必須、application/json | リクエスト形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `classificationId` | 文字列 | 必須、uuid | 税分類ID |
| 2 | `salesForm` | 文字列 | 必須、`DELIVERY` / `TAKEOUT` / `DINE_IN` | 販売形態 |
| 3 | `rateBps` | 整数 | 必須、0以上、10000以下 | 税率（bps） |
| 4 | `effectiveFrom` | 文字列 | 必須、date | 適用開始（含む） |
| 5 | `effectiveTo` | 文字列 / null | 任意 | 適用終了（含まない、nullはOPEN） |

#### リクエスト例

```json
{
  "classificationId": "44444444-4444-4444-8444-444444444444",
  "salesForm": "DELIVERY",
  "rateBps": 1000,
  "effectiveFrom": "2027-01-01",
  "effectiveTo": null
}
```

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `ETag` | 文字列 | 対象リソースの強いETag、必須 |
| 2 | `Location` | 文字列 | 作成リソースのURI、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `id` | 文字列 | サーバー生成内部ID、必須、uuid |
| 2 | `version` | 整数 | リソース版、必須、int64、0以上 |
| 3 | `updatedAt` | 文字列 | サーバー更新時刻、必須、date-time |
| 4 | `classificationId` | 文字列 | 税分類ID、必須、uuid |
| 5 | `salesForm` | 文字列 | 販売形態、必須、`DELIVERY` / `TAKEOUT` / `DINE_IN` |
| 6 | `rateBps` | 整数 | 税率（bps）、必須、0以上、10000以下 |
| 7 | `effectiveFrom` | 文字列 | 適用開始（含む）、必須、date |
| 8 | `effectiveTo` | 文字列 / null | 適用終了（含まない、nullはOPEN）、必須 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `201` | 成功 |
| `400` | JSON構文/クエリ形式不正 |
| `401` | 認証不能 |
| `403` | 権限・用途不許可 |
| `404` | 対象なしまたは開示不可 |
| `409` | 状態・期間重複・参照・冪等キー競合 |
| `422` | 入力・業務不変条件違反 |
| `429` | 制限超過 |
| `503` | 依存障害 |

### 201 Created

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "version": 1,
  "updatedAt": "2026-12-30T10:00:00Z",
  "classificationId": "44444444-4444-4444-8444-444444444444",
  "salesForm": "DELIVERY",
  "rateBps": 1000,
  "effectiveFrom": "2027-01-01",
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
