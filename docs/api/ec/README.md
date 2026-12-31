# ECバック API定義書

#117 詳細設計候補。[OpenAPI](../ec.openapi.json) ／ [UC/Service](../../EC_API_ERD_USECASES.md) ／ [ERD・重要TX](../../EC_DATA_MODEL.md)

正本IDの `uuid` は[共通契約 #155](../../ORDER_EVENT_ID_CONTRACT.md)の小文字・ハイフン付き36字。既存外部ID・業務キー・相関ID・コードはそれぞれの既存文字列契約を維持する。

## CAT

| API | Method | Endpoint |
|---|---|---|
| [商品検索](search-ec-products.md) | GET | `/ec-products` |
| [商品照会](lookup-ec-product.md) | GET | `/ec-products/{productId}` |
| [商品登録](create-ec-product.md) | POST | `/ec-products` |
| [商品更新](update-ec-product.md) | PATCH | `/ec-products/{productId}` |
| [販売SKU追加](add-ec-sku.md) | POST | `/ec-products/{productId}/skus` |
| [販売SKU照会](lookup-ec-sku.md) | GET | `/ec-products/{productId}/skus/{skuId}` |
| [販売SKU更新](update-ec-sku.md) | PATCH | `/ec-products/{productId}/skus/{skuId}` |
| [販売SKU廃止](retire-ec-sku.md) | DELETE | `/ec-products/{productId}/skus/{skuId}` |
| [EC価格版検索](search-ec-prices.md) | GET | `/ec-products/{productId}/skus/{skuId}/prices` |
| [EC価格版登録](create-ec-price.md) | POST | `/ec-products/{productId}/skus/{skuId}/prices` |
| [EC価格版照会](lookup-ec-price.md) | GET | `/ec-products/{productId}/skus/{skuId}/prices/{priceId}` |
| [将来価格版更新](update-ec-price.md) | PATCH | `/ec-products/{productId}/skus/{skuId}/prices/{priceId}` |
| [販促カテゴリ検索](search-ec-categories.md) | GET | `/ec-categories` |
| [販促カテゴリ照会](lookup-ec-category.md) | GET | `/ec-categories/{categoryId}` |
| [販促カテゴリ登録](create-ec-category.md) | POST | `/ec-categories` |
| [販促カテゴリ更新](update-ec-category.md) | PATCH | `/ec-categories/{categoryId}` |
| [販促カテゴリ廃止](retire-ec-category.md) | DELETE | `/ec-categories/{categoryId}` |
| [商品画像登録](create-catalog-image.md) | POST | `/catalog-images` |
| [商品画像照会](lookup-catalog-image.md) | GET | `/catalog-images/{imageId}` |

## CART

| API | Method | Endpoint |
|---|---|---|
| [カート作成](create-cart.md) | POST | `/carts` |
| [カート照会](lookup-cart.md) | GET | `/carts/{cartId}` |
| [商品追加](add-cart-item.md) | POST | `/carts/{cartId}/items` |
| [カート明細照会](lookup-cart-item.md) | GET | `/carts/{cartId}/items/{skuId}` |
| [数量変更](update-cart-item.md) | PATCH | `/carts/{cartId}/items/{skuId}` |
| [商品除去](remove-cart-item.md) | DELETE | `/carts/{cartId}/items/{skuId}` |
| [匿名カート引継ぎ](create-cart-claim.md) | POST | `/cart-claims` |
| [引継ぎ結果照会](lookup-cart-claim.md) | GET | `/cart-claims/{claimId}` |

## ADDRESS

| API | Method | Endpoint |
|---|---|---|
| [配送先検索](search-delivery-addresses.md) | GET | `/delivery-addresses` |
| [配送先登録](create-delivery-address.md) | POST | `/delivery-addresses` |
| [配送先照会](lookup-delivery-address.md) | GET | `/delivery-addresses/{addressId}` |
| [配送先更新](update-delivery-address.md) | PATCH | `/delivery-addresses/{addressId}` |
| [配送先削除](delete-delivery-address.md) | DELETE | `/delivery-addresses/{addressId}` |

## PAYMENT_METHOD

| API | Method | Endpoint |
|---|---|---|
| [支払手段検索](search-payment-methods.md) | GET | `/payment-methods` |
| [支払手段登録](create-payment-method.md) | POST | `/payment-methods` |
| [支払手段照会](lookup-payment-method.md) | GET | `/payment-methods/{methodId}` |
| [支払手段解除](remove-payment-method.md) | DELETE | `/payment-methods/{methodId}` |

## CHECKOUT

| API | Method | Endpoint |
|---|---|---|
| [Checkout開始](create-checkout.md) | POST | `/checkouts` |
| [Checkout照会](lookup-checkout.md) | GET | `/checkouts/{checkoutId}` |
| [Checkout入力更新・Checkout取消](update-checkout.md) | PATCH | `/checkouts/{checkoutId}` |
| [決済試行開始](create-payment-attempt.md) | POST | `/checkouts/{checkoutId}/payment-attempts` |
| [決済試行検索](search-payment-attempts.md) | GET | `/checkouts/{checkoutId}/payment-attempts` |
| [決済試行照会](lookup-payment-attempt.md) | GET | `/checkouts/{checkoutId}/payment-attempts/{attemptId}` |

## ORDER

| API | Method | Endpoint |
|---|---|---|
| [注文検索](search-orders.md) | GET | `/orders` |
| [注文照会](lookup-order.md) | GET | `/orders/{orderId}` |
| [出荷準備開始・注文取消・配送完了記録](update-order.md) | PATCH | `/orders/{orderId}` |
| [出荷確定操作](create-shipment.md) | POST | `/shipments` |
| [出荷結果照会](lookup-shipment.md) | GET | `/shipments/{shipmentId}` |

## RETURN

| API | Method | Endpoint |
|---|---|---|
| [返品依頼検索](search-order-returns.md) | GET | `/order-returns` |
| [返品依頼登録](create-order-return.md) | POST | `/order-returns` |
| [返品依頼照会](lookup-order-return.md) | GET | `/order-returns/{returnId}` |
| [現品検品・承認・返品申請取消](update-order-return.md) | PATCH | `/order-returns/{returnId}` |

## DOC

| API | Method | Endpoint |
|---|---|---|
| [取引証憑検索](search-transaction-documents.md) | GET | `/transaction-documents` |
| [取引証憑照会](lookup-transaction-document.md) | GET | `/transaction-documents/{documentId}` |
| [取引証憑PDF取得](download-transaction-document.md) | GET | `/transaction-documents/{documentId}/content` |

## CLOSURE

| API | Method | Endpoint |
|---|---|---|
| [取引受付閉鎖準備](create-member-transaction-closure.md) | POST | `/member-transaction-closures` |
| [取引受付閉鎖照会](lookup-member-transaction-closure.md) | GET | `/member-transaction-closures/{requestId}` |
| [取引受付閉鎖確定・取引受付閉鎖準備取消](update-member-transaction-closure.md) | PATCH | `/member-transaction-closures/{requestId}` |

## RECOVERY

| API | Method | Endpoint |
|---|---|---|
| [復旧対象検索](search-recovery-operations.md) | GET | `/recovery-operations` |
| [復旧対象照会](lookup-recovery-operation.md) | GET | `/recovery-operations/{operationId}` |
| [手動復旧再試行](create-recovery-replay.md) | POST | `/recovery-replays` |
| [再試行状態照会](lookup-recovery-replay.md) | GET | `/recovery-replays/{replayId}` |

## PRIVACY

| API | Method | Endpoint |
|---|---|---|
| [個別削除要請記録](create-privacy-erasure-case.md) | POST | `/privacy-erasure-cases` |
| [個別削除結果照会](lookup-privacy-erasure-case.md) | GET | `/privacy-erasure-cases/{caseId}` |

エラー応答は [共通Problem Details契約](../PROBLEM_DETAILS.md)（`application/problem+json`、401時の `WWW-Authenticate`）に従う。
