# 商品一括取込

| 項目 | 内容 |
|---|---|
| サブシステム | 商品マスタ基盤（product-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /product-imports/{productImportId}` |
| Audience | `product-api` |
| 必要権限 | `product.import` AND `product.write`（本人のみ） |
| UC | 37 |

## 概要

検証成功済かつ有効期限内の受領結果を明示確定する（ProductImportApplicationService.importProducts）。型付きstagingから最新集約/参照版を再照合・再検証し、全商品/SKU・監査・結果を同一TXで保存。版/参照競合時は全体拒否、部分成功なし。本人認可を確認後、同一キー・入力の成功済み再送は元のIf-Matchが古くても200、再実行しない。別キーでAPPLIEDを確定する場合は409（If-Match不一致なら412）。期限切れVALIDATED/EXPIREDは410、保持期限削除後は404。

閉域API。管理BFF・Method Securityで認証/用途と担当者を照合。[詳細設計](../../PRODUCT_CSV_IMPORT.md)

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `Authorization` | 文字列 | 必須、Bearer access token | staff realm/product-api |
| `Idempotency-Key` | 文字列 | 必須、16〜128文字 | 同一主体・操作、別入力409 |
| `X-Reason-Code` | 文字列 | 必須、1〜64文字 | 非PII操作理由 |
| `If-Match` | 文字列 | 必須、強いETag | 取込リソース版 |
| `Content-Type` | 文字列 | 必須、application/merge-patch+json | 形式 |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `productImportId` | 文字列 | 必須、uuid | 対象取込ID |

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `state` | 文字列 | 必須、APPLIED | 確定要求 |

```json
{"state":"APPLIED"}
```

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
| 200 | 取込確定/同一キー再送 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 権限不許可 |
| 404 | 対象なし/開示不可 |
| 409 | 取り込み状態・参照/冪等競合 |
| 410 | 期限切れ |
| 412 | 取込版不一致 |
| 422 | 入力不正 |
| 429 | 制限超過 |
| 503 | 依存障害・結果不明 |

### 正常例

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "templateVersion": "v1",
  "state": "APPLIED",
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
  "appliedAt": "2026-12-31T00:01:00Z",
  "version": 1
}
```

[OpenAPI](../product.openapi.json) ／ [API一覧](README.md)
