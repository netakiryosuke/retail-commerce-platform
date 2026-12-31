# CSVテンプレート取得

| 項目 | 内容 |
|---|---|
| サブシステム | 商品マスタ基盤（product-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /product-import-templates/{templateVersion}` |
| Audience | `product-api` |
| 必要権限 | `product.import` |
| UC | 34 |

## 概要

固定の自社標準v1ヘッダをUTF-8 CSVで取得。商品データは含めない。

閉域API。管理BFF・Method Securityで認証/用途と担当者を照合。[詳細設計](../../PRODUCT_CSV_IMPORT.md)

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `Authorization` | 文字列 | 必須、Bearer access token | staff realm/product-api |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `templateVersion` | 文字列 | 必須、v1 | 対応版 |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

Content-Disposition: attachment; filename=product-import-v1.csv

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| 本文 | 文字列 | 必須、text/csv | 固定ヘッダUTF-8 CSV |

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

```csv
product_operation,product_code,product_name,brand_code,category_code,sku_operation,sku_code,jan,color,size,tax_classification_code,standard_price_yen,standard_price_type,point_earn_allowed,point_redeem_allowed
```

[OpenAPI](../product.openapi.json) ／ [API一覧](README.md)
