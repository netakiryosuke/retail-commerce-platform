# 在庫基盤 API定義書

#118 詳細設計候補。[OpenAPI](../inventory.openapi.json) ／ [ERD・UC・詳細設計](../../INVENTORY_API_ERD_USECASES.md)

| API | Method | Endpoint |
|---|---|---|
| [在庫検索](search-inventories.md) | GET | `/inventories` |
| [SKU在庫登録](create-inventory.md) | POST | `/inventories` |
| [在庫照会](lookup-inventory.md) | GET | `/inventories/{skuId}` |
| [販売可能数検索](search-inventory-availabilities.md) | GET | `/inventory-availabilities` |
| [調整履歴検索](search-inventory-adjustments.md) | GET | `/inventory-adjustments` |
| [入荷・在庫調整](create-inventory-adjustment.md) | POST | `/inventory-adjustments` |
| [調整履歴照会](lookup-inventory-adjustment.md) | GET | `/inventory-adjustments/{adjustmentId}` |
| [引当検索](search-inventory-reservations.md) | GET | `/inventory-reservations` |
| [一括一時引当](create-inventory-reservation.md) | POST | `/inventory-reservations` |
| [引当照会](lookup-inventory-reservation.md) | GET | `/inventory-reservations/{reservationId}` |
| [正式引当・解放](update-inventory-reservation.md) | PATCH | `/inventory-reservations/{reservationId}` |
| [期限延長](create-inventory-reservation-extension.md) | POST | `/inventory-reservation-extensions` |
| [期限延長結果照会](lookup-inventory-reservation-extension.md) | GET | `/inventory-reservation-extensions/{extensionId}` |
| [一括出荷](create-inventory-shipment.md) | POST | `/inventory-shipments` |
| [出荷結果照会](lookup-inventory-shipment.md) | GET | `/inventory-shipments/{shipmentId}` |
| [再販可能返品入庫](create-inventory-return.md) | POST | `/inventory-returns` |
| [返品入庫結果照会](lookup-inventory-return.md) | GET | `/inventory-returns/{returnId}` |

共通型・Unicode・Domain/DB制約は[詳細設計 §3.1](../../INVENTORY_API_ERD_USECASES.md) 参照。調整履歴検索の要素も同じ InventoryAdjustment、明細の数量は1〜9,007,199,254,740,991。#250候補に限り通常Inventoryの `updatedAt` を必須追加（`evaluatedAt` とは別の保存時刻）。他のHTTP・JSONフィールド、用途限定InventoryAvailabilityは変更しない。

エラー応答は [共通Problem Details契約](../PROBLEM_DETAILS.md)（`application/problem+json`、401時の `WWW-Authenticate`）に従う。
