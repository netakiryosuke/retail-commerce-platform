# CSV受領

| 項目 | 内容 |
|---|---|
| サブシステム | 商品マスタ基盤（product-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /product-imports` |
| Audience | `product-api` |
| 必要権限 | `product.import` AND `product.write` |
| UC | 35 |

## 概要

ファイルを受領し、内部処理として全行の仮検証、既存版・参照の解決、プレビュー作成を行う（ProductImportApplicationService.receive）。商品は変更しない。業務エラーは201でINVALIDと行番号/エラーコード。構文/形式/上限違反は取込リソースを作成しない（422/413/415）。同一キー・同一入力の再送は同じIDの現在の結果を201/Location/ETagで返す。

閉域API。管理BFF・Method Securityで認証/用途と担当者を照合。[詳細設計](../../PRODUCT_CSV_IMPORT.md)

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `Authorization` | 文字列 | 必須、Bearer access token | staff realm/product-api |
| `Idempotency-Key` | 文字列 | 必須、16〜128文字 | 同一主体・操作、別入力409 |
| `X-Reason-Code` | 文字列 | 必須、1〜64文字 | 非PII操作理由 |
| `Content-Type` | 文字列 | 必須、multipart/form-data | boundary付き |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `templateVersion` | 文字列 | 必須、v1 | CSV版 |
| `file` | ファイル | 必須、text/csv、UTF-8、2 MiB以下・ヘッダを除く論理データ1000行以下 | [標準CSV例](../../product-import-example-v1.csv) |

multipartのfileパートにCSVを添付、templateVersion=v1。

## レスポンス

### 正常系 ResponseHeader

ETag: 取込版、Location: /product-imports/{productImportId}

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
| 201 | 検証結果を作成（VALIDATED/INVALID）／同一キー再送（現在の結果） |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 権限不許可 |
| 404 | 対象なし/開示不可 |
| 409 | 冪等競合 |
| 413 | 上限超過 |
| 415 | 未対応形式 |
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

### INVALID例

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "templateVersion": "v1",
  "state": "INVALID",
  "rowCount": 3,
  "errorCount": 1,
  "createdProductCount": 0,
  "updatedProductCount": 0,
  "createdSkuCount": 0,
  "updatedSkuCount": 0,
  "unchangedSkuCount": 0,
  "errors": [
    {
      "rowNumber": 4,
      "columnName": "sku_code",
      "errorCode": "SKU_NOT_FOUND"
    }
  ],
  "createdAt": "2026-12-31T00:00:00Z",
  "expiresAt": "2027-01-01T00:00:00Z",
  "appliedAt": null,
  "version": 0
}
```
