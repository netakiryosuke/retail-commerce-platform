# 売上・返品伝票検索

| 項目 | 内容 |
| --- | --- |
| サブシステム | 基幹売上基盤（core-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /sales-documents` |
| Audience | `core-api` |
| 必要権限 | `sales.read` |

## 概要

出荷・返品確定業務日、元注文、伝票種別で検索。売上/赤伝は不変、返品額は負。原価・PIIなし。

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
| 3 | `orderId` | 文字列 | 任意、標準uuid（小文字36字） | 元Order ID |
| 4 | `kind` | 文字列 | 任意、`SALE` / `RETURN` | 伝票種別 |
| 5 | `page` | 整数 | 任意、0以上、省略時 0 | 0始まりページ |
| 6 | `size` | 整数 | 任意、1以上、100以下、省略時 20 | ページサイズ上限100 |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `content` | 配列<オブジェクト> | ページ内結果、必須、最大100件 |
| 2 | `content[].id` | 文字列 | 基幹伝票ID、必須、uuid |
| 3 | `content[].kind` | 文字列 | 伝票区分、必須、`SALE` / `RETURN` |
| 4 | `content[].orderId` | 文字列 | EC元注文ID、必須、標準uuid（小文字36字） |
| 5 | `content[].sourceId` | 文字列 | EC出荷/返品業務ID、必須、標準uuid（小文字36字） |
| 6 | `content[].originalDocumentId` | 文字列 / null | 元売上伝票ID（売上はnull）、必須 |
| 7 | `content[].eventId` | 文字列 | 元イベントID、必須、uuid |
| 8 | `content[].businessDate` | 文字列 | JST業務日、必須、date |
| 9 | `content[].occurredAt` | 文字列 | EC確定時刻、必須、date-time |
| 10 | `content[].postedAt` | 文字列 | 基幹処理時刻、必須、date-time |
| 11 | `content[].currency` | 文字列 | 通貨、必須、`JPY` |
| 12 | `content[].grossAmount` | 整数 | 値引前税込額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 13 | `content[].pointDiscountAmount` | 整数 | ポイント値引額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 14 | `content[].chargeAmount` | 整数 | 請求/返金税込額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 15 | `content[].taxAmount` | 整数 | 税額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 16 | `content[].netSalesAmount` | 整数 | 税抜売上額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 17 | `content[].lines` | 配列<オブジェクト> | 伝票明細、必須 |
| 18 | `content[].lines[].lineId` | 文字列 | 元明細ID、必須、標準uuid（小文字36字） |
| 19 | `content[].lines[].originalLineId` | 文字列 / null | 返品元売上明細ID、必須、非null時は標準uuid（小文字36字） |
| 20 | `content[].lines[].lineType` | 文字列 | 商品/送料区分、必須、`PRODUCT` / `SHIPPING` |
| 21 | `content[].lines[].skuId` | 文字列 / null | SKU ID（送料はnull）、必須 |
| 22 | `content[].lines[].skuName` | 文字列 / null | 出荷時SKU名、必須 |
| 23 | `content[].lines[].categoryId` | 文字列 / null | 会社共通分類ID（送料はnull）、必須 |
| 24 | `content[].lines[].categoryName` | 文字列 / null | 出荷時会社共通分類名、必須 |
| 25 | `content[].lines[].quantity` | 整数 | 数量（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 26 | `content[].lines[].grossAmount` | 整数 | 値引前税込額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 27 | `content[].lines[].pointDiscountAmount` | 整数 | ポイント値引額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 28 | `content[].lines[].chargeAmount` | 整数 | 請求/返金税込額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 29 | `content[].lines[].taxAmount` | 整数 | 税額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 30 | `content[].lines[].netSalesAmount` | 整数 | 税抜売上額（返品は負）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 31 | `content[].lines[].taxRateBasisPoints` | 整数 | 税率bps、必須、0以上、10000以下 |
| 32 | `page` | 整数 | ページ番号、必須、0以上 |
| 33 | `size` | 整数 | ページサイズ、必須、1以上、100以下 |
| 34 | `totalElements` | 整数 | 総件数、必須、int64、0以上、9007199254740991以下 |
| 35 | `totalPages` | 整数 | 総ページ数、必須、int64、0以上、9007199254740991以下 |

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
      "id": "11111111-1111-4111-8111-111111111111",
      "kind": "SALE",
      "orderId": "018f0000-0000-7000-8000-000000000001",
      "sourceId": "018f0000-0000-7000-8000-000000000004",
      "originalDocumentId": null,
      "eventId": "22222222-2222-4222-8222-222222222222",
      "businessDate": "2026-12-30",
      "occurredAt": "2026-12-30T10:00:00Z",
      "postedAt": "2026-12-30T10:00:02Z",
      "currency": "JPY",
      "grossAmount": 1080,
      "pointDiscountAmount": 80,
      "chargeAmount": 1000,
      "taxAmount": 74,
      "netSalesAmount": 926,
      "lines": [
        {
          "lineId": "018f0000-0000-7000-8000-000000000006",
          "originalLineId": null,
          "lineType": "PRODUCT",
          "skuId": "33333333-3333-4333-8333-333333333333",
          "skuName": "サンプル食品",
          "categoryId": "44444444-4444-4444-8444-444444444444",
          "categoryName": "食品",
          "quantity": 1,
          "grossAmount": 1080,
          "pointDiscountAmount": 80,
          "chargeAmount": 1000,
          "taxAmount": 74,
          "netSalesAmount": 926,
          "taxRateBasisPoints": 800
        }
      ]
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

エラーコード名は設計候補。原価やPII、生tokenをログに出力しない。

[OpenAPI定義書](../core.openapi.json) ／ [基幹API一覧](README.md)
