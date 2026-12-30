# EC注文イベント v1 サンプル

[JSON Schema](../order-event.v1.schema.json)。個人情報・原価なし。初期契約レビュー/Consumer実装・結合テストのベース。

- [OrderAccepted](order-accepted.json)：予約80pt、売上前。
- [OrderCancelled](order-cancelled.json)：Accepted→Cancelledの分岐。同じ注文のAccepted→Shippedとは別シナリオ。同時適用しない。
- [OrderShipped](order-shipped.json)：食品税込1,080円、80pt値引、商品税込1,000円/税74円/税抜926円、送料300円/税27円、カード計1,300円、付与9pt。
- [ReturnRefunded](return-refunded.json)：出荷済み商品1個の返品（再販可）。元配賦に基づきカード1,000円、80pt返還、9pt取消。自己都合で送料は返金しない例。

実装ではJSON Schema形式検証と、行合計/元配賦/税・数量・重複/順序の業務検証を別々に行う。