# 商品マスタ基盤 API定義書

#116 POレビュー候補。APIごとのHTTP契約と例。[OpenAPI 3.1](../product.openapi.json) ／ [詳細設計](../../PRODUCT_API_ERD_USECASES.md)

正本IDの `uuid` は[共通契約 #155](../../ORDER_EVENT_ID_CONTRACT.md)の小文字・ハイフン付き36字。既存外部ID・業務キー・相関ID・コードはそれぞれの既存文字列契約を維持する。

#250候補：通常のSKU成功応答は所属Productの `productId`（必須）を含む。Product内包・子URIで所属一致。登録/更新入力、原価・在庫M2Mの権限、HTTP Methodは変更しない。

| API | Method | Endpoint |
| --- | --- | --- |
| [商品検索](list-products.md) | GET | `/products` |
| [商品登録](create-product.md) | POST | `/products` |
| [商品照会](get-product.md) | GET | `/products/{productId}` |
| [商品更新](update-product.md) | PATCH | `/products/{productId}` |
| [商品廃止](retire-product.md) | DELETE | `/products/{productId}` |
| [SKU追加](create-sku.md) | POST | `/products/{productId}/skus` |
| [SKU照会](get-sku.md) | GET | `/products/{productId}/skus/{skuId}` |
| [SKU更新](update-sku.md) | PATCH | `/products/{productId}/skus/{skuId}` |
| [SKU廃止](retire-sku.md) | DELETE | `/products/{productId}/skus/{skuId}` |
| [ブランド検索](list-brands.md) | GET | `/brands` |
| [ブランド登録](create-brand.md) | POST | `/brands` |
| [ブランド照会](get-brand.md) | GET | `/brands/{brandId}` |
| [ブランド更新](update-brand.md) | PATCH | `/brands/{brandId}` |
| [ブランド廃止](retire-brand.md) | DELETE | `/brands/{brandId}` |
| [共通商品分類検索](list-product-categories.md) | GET | `/product-categories` |
| [共通商品分類登録](create-product-category.md) | POST | `/product-categories` |
| [共通商品分類照会](get-product-category.md) | GET | `/product-categories/{categoryId}` |
| [共通商品分類更新](update-product-category.md) | PATCH | `/product-categories/{categoryId}` |
| [共通商品分類廃止](retire-product-category.md) | DELETE | `/product-categories/{categoryId}` |
| [税分類検索](list-tax-classifications.md) | GET | `/tax-classifications` |
| [税分類登録](create-tax-classification.md) | POST | `/tax-classifications` |
| [税分類照会](get-tax-classification.md) | GET | `/tax-classifications/{classificationId}` |
| [税分類更新](update-tax-classification.md) | PATCH | `/tax-classifications/{classificationId}` |
| [税分類廃止](retire-tax-classification.md) | DELETE | `/tax-classifications/{classificationId}` |
| [税率版検索](list-tax-rates.md) | GET | `/tax-rates` |
| [税率版登録](create-tax-rate.md) | POST | `/tax-rates` |
| [税率版照会](get-tax-rate.md) | GET | `/tax-rates/{rateId}` |
| [税率版更新](update-tax-rate.md) | PATCH | `/tax-rates/{rateId}` |
| [SKU原価版検索・基幹原価照会](list-sku-costs.md) | GET | `/sku-costs` |
| [SKU原価版登録](create-sku-cost.md) | POST | `/sku-costs` |
| [SKU原価版照会](get-sku-cost.md) | GET | `/sku-costs/{costId}` |
| [SKU原価版更新](update-sku-cost.md) | PATCH | `/sku-costs/{costId}` |
| [CSVテンプレート取得](download-product-import-template.md) | GET | `/product-import-templates/{templateVersion}` |
| [CSV受領](validate-product-import.md) | POST | `/product-imports` |
| [取込状態・結果照会](lookup-product-import.md) | GET | `/product-imports/{productImportId}` |
| [商品一括取込](apply-product-import.md) | PATCH | `/product-imports/{productImportId}` |

エラー応答は [共通Problem Details契約](../PROBLEM_DETAILS.md)（`application/problem+json`、401時の `WWW-Authenticate`）に従う。
