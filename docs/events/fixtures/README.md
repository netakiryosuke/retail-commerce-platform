# EC注文イベント v1 サンプル

[JSON Schema](../order-event.v1.schema.json)。個人情報・原価なし。初期契約レビュー/Consumer実装・結合テストのベース。#155の正本UUID契約により従来パスのサンプルは正規UUIDに置き換える。既存金額・数量・会員/SKU/原価参照関係、順序・分岐は維持する。

- [OrderAccepted](order-accepted.json)：予約80pt、売上前。
- [OrderCancelled](order-cancelled.json)：Accepted→Cancelledの分岐。同じ注文のAccepted→Shippedとは別シナリオ。同時適用しない。
- [OrderShipped](order-shipped.json)：食品税込1,080円、80pt値引、商品税込1,000円/税74円/税抜926円、送料300円/税27円、カード計1,300円、付与9pt。
- [ReturnRefunded](return-refunded.json)：出荷済み商品1個の返品（再販可）。元配賦に基づきカード1,000円、80pt返還、9pt取消。自己都合で送料は返金しない例。

実装ではJSON Schema形式検証と、行合計/元配賦/税・数量・重複/順序の業務検証を別々に行う。
- [0pt OrderAccepted](order-accepted-zero-points.json) → [0pt OrderShipped](order-shipped-zero-points.json)：予約なしの別注文でsequence=1→2、同じ正本会員と商品。予約生成・EC逆GETなしで順序記録、出荷で付与10pt（商品税抜1,000円）、基幹は商品税込1,080円＋送料300円を計上する。既存の80pt分岐とは独立した注文。

`legacy/` に移した4ファイルは旧バイト列を保持した説明用・負例（現在のUUID契約では失敗する）。旧schemaでの検証は変更前のGit履歴を固定して行い、新規Consumerの正例/結合試験に旧ファイルを混ぜない。v1を実装/配信前に確定する候補であり、既存配信済みv1を同じversionで置き換えることは許さない。詳細の受入と正本seed・境界試験は[識別子契約](../../ORDER_EVENT_ID_CONTRACT.md)を参照。
