# 取込状態・結果照会

| 項目 | 内容 |
|---|---|
| サブシステム | 商品マスタ基盤（product-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /product-imports/{productImportId}` |
| Audience | `product-api` |
| 必要権限 | `product.import`（本人のみ） |
| UC | 36 |

## 概要

本人の取込結果を参照。エラーに原文を返さず、状態・件数・結果・論理レコード番号を返す。期限切れのVALIDATEDはEXPIREDとして200。90日保持期限削除後は404。

閉域API。管理BFF・Method Securityで認証/用途と担当者を照合。[詳細設計](../../PRODUCT_CSV_IMPORT.md)

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `Authorization` | 文字列 | 必須、Bearer access token | staff realm/product-api |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `productImportId` | 文字列 | 必須、uuid | 対象取込ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

ETag: 取込版

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須 | 取込の情報 |
| `templateVersion` | 文字列 | 必須 | 取込の情報 |
| `state` | 文字列 | 必須 | INVALID / VALIDATED / APPLIED / STALE / EXPIRED |
| `rowCount` | 整数 | 必須 | 件数（プレビューは見込） |
| `errorCount` | 整数 | 必須 | 件数（プレビューは見込） |
| `createdProductCount` | 整数 | 必須 | 件数（プレビューは見込） |
| `updatedProductCount` | 整数 | 必須 | 件数（プレビューは見込） |
| `createdSkuCount` | 整数 | 必須 | 件数（プレビューは見込） |
| `updatedSkuCount` | 整数 | 必須 | 件数（プレビューは見込） |
| `unchangedSkuCount` | 整数 | 必須 | 件数（プレビューは見込） |
| `errors` | ProductImportError[] | 必須, 最大1000件 | rowNumber（論理レコード番号）、columnName、errorCode（原値なし） |
| `createdAt` | 文字列 | 必須 | 取込の情報 |
| `expiresAt` | 文字列 | 必須 | 取込の情報 |
| `appliedAt` | 文字列 / null | 必須 | 取込の情報 |
| `version` | 整数 | 必須 | 状態版 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 200 | 成功 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 権限不許可 |
| 404 | 対象なし/開示不可 |
| 422 | 入力不正 |
| 429 | 制限超過 |
| 503 | 依存障害・結果不明 |

### 正常例

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "templateVersion": "v1",
  "state": "VALIDATED",
  "rowCount": 3,
  "errorCount": 0,
  "createdProductCount": 1,
  "updatedProductCount": 1,
  "createdSkuCount": 2,
  "updatedSkuCount": 1,
  "unchangedSkuCount": 0,
  "errors": [],
  "createdAt": "2026-12-31T00:00:00Z",
  "expiresAt": "2027-01-01T00:00:00Z",
  "appliedAt": null,
  "version": 0
}
```

[OpenAPI](../product.openapi.json) ／ [API一覧](README.md)
