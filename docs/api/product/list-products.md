# 商品検索

| 項目 | 内容 |
| --- | --- |
| サブシステム | 商品マスタ基盤（product-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /products` |
| Audience | `product-api` |
| 必要権限 | `product.read` |

## 概要

共通商品一覧、SKU内包、原価を返さない。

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
| 1 | `code` | 文字列 | 任意、最小1文字、最大64文字 | 商品コード |
| 2 | `name` | 文字列 | 任意、最小1文字、最大200文字 | 商品名 |
| 3 | `brandId` | 文字列 | 任意、uuid | ブランド |
| 4 | `categoryId` | 文字列 | 任意、uuid | 分類 |
| 5 | `status` | 文字列 | 任意、`ACTIVE` / `RETIRED` | 状態 |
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
| 1 | `content` | 配列<オブジェクト> | ページ内一覧、必須、最大100件 |
| 2 | `content[].id` | 文字列 | サーバー生成内部ID、必須、uuid |
| 3 | `content[].version` | 整数 | リソース版、必須、int64、0以上 |
| 4 | `content[].updatedAt` | 文字列 | サーバー更新時刻、必須、date-time |
| 5 | `content[].code` | 文字列 | 業務コード（不変）、必須、最小1文字、最大64文字、Unicode Cc不可 |
| 6 | `content[].name` | 文字列 | 名称、必須、最小1文字、最大200文字、Unicode Cc不可 |
| 7 | `content[].brandId` | 文字列 | ブランドID、必須、uuid |
| 8 | `content[].categoryId` | 文字列 | 共通商品分類ID、必須、uuid |
| 9 | `content[].status` | 文字列 | 状態、必須、`ACTIVE` / `RETIRED` |
| 10 | `content[].skus` | 配列<オブジェクト> | 商品に属するSKU、必須、最小1件、最大100件 |
| 11 | `content[].skus[].id` | 文字列 | サーバー生成内部ID、必須、uuid |
| 12 | `content[].skus[].productId` | 文字列 | 所属商品ID、必須、uuid |
| 13 | `content[].skus[].version` | 整数 | リソース版、必須、int64、0以上 |
| 14 | `content[].skus[].updatedAt` | 文字列 | サーバー更新時刻、必須、date-time |
| 15 | `content[].skus[].code` | 文字列 | 業務コード（不変）、必須、最小1文字、最大64文字、Unicode Cc不可 |
| 16 | `content[].skus[].jan` | 文字列 / null | JAN（任意）、必須、`^(?:[0-9]{8}\|[0-9]{13})$` |
| 17 | `content[].skus[].color` | 文字列 / null | 色（任意）、必須、非NULL時Unicode Cc不可 |
| 18 | `content[].skus[].size` | 文字列 / null | サイズ（任意）、必須、非NULL時Unicode Cc不可 |
| 19 | `content[].skus[].taxClassificationId` | 文字列 | 税分類ID、必須、uuid |
| 20 | `content[].skus[].standardPrice` | オブジェクト | 必須、オブジェクト |
| 21 | `content[].skus[].standardPrice.yen` | 整数 | 標準価格（整数円）、必須、int64、0以上、9007199254740991以下 |
| 22 | `content[].skus[].standardPrice.type` | 文字列 | 内税／外税、必須、`INCLUSIVE` / `EXCLUSIVE` |
| 23 | `content[].skus[].pointEarnAllowed` | 真偽値 | 共通契約上ポイント付与可、必須 |
| 24 | `content[].skus[].pointRedeemAllowed` | 真偽値 | 共通契約上ポイント利用可、必須 |
| 25 | `content[].skus[].status` | 文字列 | 状態、必須、`ACTIVE` / `RETIRED` |
| 26 | `page` | 整数 | 0始まりページ、必須、0以上 |
| 27 | `size` | 整数 | ページサイズ、必須、1以上、100以下 |
| 28 | `totalElements` | 整数 | 総件数、必須、int64、0以上 |
| 29 | `totalPages` | 整数 | 総ページ数、必須、0以上 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 成功 |
| `400` | JSON構文/クエリ形式不正 |
| `401` | 認証不能 |
| `403` | 権限・用途不許可 |
| `404` | 対象なしまたは開示不可 |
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
      "code": "SAMPLE-001",
      "name": "サンプル商品",
      "brandId": "22222222-2222-4222-8222-222222222222",
      "categoryId": "33333333-3333-4333-8333-333333333333",
      "status": "ACTIVE",
      "skus": [
        {
          "id": "55555555-5555-4555-8555-555555555555",
          "productId": "11111111-1111-4111-8111-111111111111",
          "version": 1,
          "updatedAt": "2026-12-30T10:00:00Z",
          "code": "SKU-001",
          "jan": null,
          "color": null,
          "size": null,
          "taxClassificationId": "44444444-4444-4444-8444-444444444444",
          "standardPrice": {
            "yen": 1000,
            "type": "INCLUSIVE"
          },
          "pointEarnAllowed": true,
          "pointRedeemAllowed": true,
          "status": "ACTIVE"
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

エラーコード名は設計候補。認可されない原価/機微情報は応答・ログに含めない。

[OpenAPI定義書](../product.openapi.json) ／ [商品マスタAPI一覧](README.md)
