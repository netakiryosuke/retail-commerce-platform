# SKU原価版検索・基幹原価照会

| 項目 | 内容 |
| --- | --- |
| サブシステム | 商品マスタ基盤（product-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /sku-costs` |
| Audience | `product-api` / `product-internal` |
| 必要権限 | `product.cost.read（staff） OR core.cost.read（M2M）` |

## 概要

従業員は原価閲覧権限。基幹M2MはskuId（1〜100件、重複不可）とeffectiveAt（出荷業務時刻）必須・page=0・size=SKU数、全SKU版が揃う場合だけ200。欠損404、重複版409。EC client拒否、税抜原価、過去版固定。

閉域API。ApplicationServiceのMethod Securityで対象・操作を認可。顧客ブラウザは直接接続せず、ECの販売情報・実在庫は別基盤。 [商品詳細設計](../../PRODUCT_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別検証済みトークン |

### PathParameters

なし

### QueryParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `skuId` | 配列<文字列> | 任意、最小1件、最大100件、重複不可 | 対象SKU ID（繰返し、最大100。基幹必須） |
| 2 | `effectiveAt` | 文字列 | 任意、date-time | 適用時点。基幹必須 |
| 3 | `page` | 整数 | 任意、0以上、省略時 0 | 0始まりページ |
| 4 | `size` | 整数 | 任意、1以上、100以下、省略時 20 | ページサイズ上限100 |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `content` | 配列<オブジェクト> | ページ内一覧、必須、最大100件 |
| 2 | `content[].id` | 文字列 | サーバー生成内部ID、必須、uuid |
| 3 | `content[].version` | 整数 | リソース版、必須、int64、0以上 |
| 4 | `content[].updatedAt` | 文字列 | サーバー更新時刻、必須、date-time |
| 5 | `content[].skuId` | 文字列 | SKUの内部ID、必須、uuid |
| 6 | `content[].unitCostYen` | 整数 | 税抜原価（整数円）、必須、int64、0以上、9007199254740991以下 |
| 7 | `content[].effectiveFrom` | 文字列 | 適用開始（含む）、必須、date-time |
| 8 | `content[].effectiveTo` | 文字列 / null | 適用終了（含まない、nullはOPEN）、必須 |
| 9 | `page` | 整数 | 0始まりページ、必須、0以上 |
| 10 | `size` | 整数 | ページサイズ、必須、1以上、100以下 |
| 11 | `totalElements` | 整数 | 総件数、必須、int64、0以上 |
| 12 | `totalPages` | 整数 | 総ページ数、必須、0以上 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 成功 |
| `400` | JSON構文/クエリ形式不正 |
| `401` | 認証不能 |
| `403` | 権限・用途不許可 |
| `404` | 対象なしまたは開示不可 |
| `409` | 状態・期間重複・参照・冪等キー競合 |
| `422` | 入力・業務不変条件違反 |
| `429` | 制限超過 |
| `503` | 依存障害 |

### 200 OK

```json
{
  "content": [
    {
      "id": "11111111-1111-4111-8111-111111111111",
      "version": 1,
      "updatedAt": "2026-12-30T10:00:00Z",
      "skuId": "55555555-5555-4555-8555-555555555555",
      "unitCostYen": 600,
      "effectiveFrom": "2027-01-01T00:00:00Z",
      "effectiveTo": null
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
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
