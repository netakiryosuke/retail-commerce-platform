# 売上レポート検索

| 項目 | 内容 |
| --- | --- |
| サブシステム | 基幹売上基盤（core-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /sales-reports` |
| Audience | `core-api` |
| 必要権限 | `sales.read` |

## 概要

JST業務日で集計。売上/返品/純売上、送料区分、税、カード、値引。返品は符号付き、共通分類の元snapshot。処理遅延/連携状態を表示。原価・粗利は含まない。

閉域API。Method Securityで対象/ロールを認可し、基幹専用BFF経由。 [基幹売上詳細設計](../../CORE_SALES_EVENTS.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 従業員専用検証済みトークン |

### PathParameters

なし

### QueryParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `from` | 文字列 | 必須、date | JST業務日の開始（含む）、最大366日 |
| 2 | `to` | 文字列 | 必須、date | JST業務日の終了（含む） |
| 3 | `groupBy` | 文字列 | 必須、`DAY` / `MONTH` / `SKU` / `CATEGORY` / `TAX_RATE` | 集計粒度 |
| 4 | `skuId` | 文字列 | 任意、uuid | SKU ID |
| 5 | `categoryId` | 文字列 | 任意、uuid | 会社共通商品分類ID |
| 6 | `page` | 整数 | 任意、0以上、省略時 0 | 0始まりページ |
| 7 | `size` | 整数 | 任意、1以上、100以下、省略時 20 | ページサイズ上限100 |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `content` | 配列<オブジェクト> | ページ内結果、必須、最大100件 |
| 2 | `content[].group` | オブジェクト | 集計キー、必須 |
| 3 | `content[].group.groupBy` | 文字列 | 集計粒度、必須、`DAY` / `MONTH` / `SKU` / `CATEGORY` / `TAX_RATE` |
| 4 | `content[].group.key` | 文字列 | キー、必須、最小1文字、最大100文字（SKU/CATEGORY時は標準uuid・小文字36字） |
| 5 | `content[].group.label` | 文字列 | 表示名、必須、最小1文字、最大200文字 |
| 6 | `content[].saleNetAmount` | 整数 | 商品売上税抜額、必須、int64、0以上、9007199254740991以下 |
| 7 | `content[].returnNetAmount` | 整数 | 商品返品税抜額（負）、必須、int64、-9007199254740991以上、0以下 |
| 8 | `content[].netProductSales` | 整数 | 純商品売上税抜額、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 9 | `content[].shippingNetAmount` | 整数 | 純送料税抜額、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 10 | `content[].taxAmount` | 整数 | 税額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 11 | `content[].cardAmount` | 整数 | カード請求/返金純額、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 12 | `content[].pointDiscountAmount` | 整数 | ポイント値引額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 13 | `content[].soldQuantity` | 整数 | 売上数量、必須、int64、0以上、9007199254740991以下 |
| 14 | `content[].returnedQuantity` | 整数 | 返品数量（負）、必須、int64、-9007199254740991以上、0以下 |
| 15 | `content[].netQuantity` | 整数 | 純数量、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 16 | `page` | 整数 | ページ番号、必須、0以上 |
| 17 | `size` | 整数 | ページサイズ、必須、1以上、100以下 |
| 18 | `totalElements` | 整数 | 総件数、必須、int64、0以上、9007199254740991以下 |
| 19 | `totalPages` | 整数 | 総ページ数、必須、int64、0以上、9007199254740991以下 |
| 20 | `asOf` | 文字列 | 集計時刻、必須、date-time |
| 21 | `pipelineStatus` | 文字列 | 連携状態、必須、`HEALTHY` / `DEGRADED` / `UNKNOWN` |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 成功 |
| `400` | 検索/入力形式不正 |
| `401` | 認証不能 |
| `403` | 対象/権限不許可 |
| `404` | 存在なしまたは開示不可 |
| `422` | 入力/業務制約違反 |
| `429` | 制限 |
| `503` | 基幹/ブローカー依存障害 |

### 200 OK

```json
{
  "content": [
    {
      "group": {
        "groupBy": "MONTH",
        "key": "2026-12",
        "label": "2026年12月"
      },
      "saleNetAmount": 926,
      "returnNetAmount": -926,
      "netProductSales": 0,
      "shippingNetAmount": 273,
      "taxAmount": 27,
      "cardAmount": 300,
      "pointDiscountAmount": 0,
      "soldQuantity": 1,
      "returnedQuantity": -1,
      "netQuantity": 0
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1,
  "asOf": "2026-12-30T10:00:00Z",
  "pipelineStatus": "HEALTHY"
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

エラーコード名は設計候補。原価やPII、生tokenをログに出力しない。

[OpenAPI定義書](../core.openapi.json) ／ [基幹API一覧](README.md)


集計は正確な整数演算と範囲検証を行い、既存JSON安全整数上限を超えた結果は明示エラー（部分結果・丸め・文字列化なし）。[共通契約](../../ORDER_EVENT_ID_CONTRACT.md)の422 `NUMERIC_RANGE_EXCEEDED` を設計候補とする。
