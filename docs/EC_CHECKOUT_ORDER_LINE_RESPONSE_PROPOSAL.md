# #250 EC Checkout／成立注文明細のHTTP表現（POレビュー候補）

**PL（Dot）｜設計候補・未承認。既存API・Domain・ERD・実装は変更しない。**  
照合基準: main `b9225ef6b5d289ee5301ad880ad0ce3546d69bc7`、[#250](https://github.com/netakiryosuke/retail-commerce-platform/issues/250) の[PO方針](https://github.com/netakiryosuke/retail-commerce-platform/issues/250#issuecomment-8267463025)、[EC UC設計](EC_API_ERD_USECASES.md)、[物理ERD](EC_PHYSICAL_ERD.md)、[データモデル](EC_DATA_MODEL.md)、[固定注文金額・税](ORDER_PAYMENT_SHIPMENT.md#7-固定した注文金額と税の改定またぎ)、[既存OpenAPI](api/ec.openapi.json)、[正本ID/数値契約](ORDER_EVENT_ID_CONTRACT.md)。#318で承認された出荷・返品の認可済み業務属性と整合させるが、同PRの別未決事項はここでは決めない。

## 1. 対象・変えない境界

- Checkout `POST /checkouts`、`GET/PATCH /checkouts/{checkoutId}` の成功応答と、Order `GET /orders`、`GET/PATCH /orders/{orderId}` の成功応答に共通する明細・金額表現のみ。現行のCheckoutとOrderは別resource、親版/If-Match、状態、認可、所有者、取引の固定値、UC署名、RequestBody、HTTP Method/Path/statusは不変。本候補でOASや個別API例を変更しない。
- 既存Checkoutの購入確認見積、成立注文の固定された顧客請求と出荷確定の税・付与・配賦を区別する。税込商品額・送料・利用pt・請求額を成立後は変えない。内税/外税単価は採用時の価格設定、注文税率は見積税率であり実際の税確定値ではない。税率またぎでも請求額不変。見込・確認中を確定値や0として偽装しない。送料は商品明細の一項目へ重複配賦しない。
- 一般の表示名／小計整形はBFF。非機密の固定業務属性は原則そのまま返す候補とし、内部制御・認可情報、他会員/カート/Checkoutの参照、原価、外部決済操作・予約キー、監査主体、hash/lease等は応答に加えない。画面上見せないことをAPI認可の代替にしない。専用出荷APIのスタッフ権限をOrderの応答から迂回しない。
- 実mainには `OrderLine` が存在（19のrecord component）、`CheckoutLine`/親Checkout・Order集約の本体は未実装。後者は承認済みERDと業務設計との対応であり、実装済みDomainや新しい永続列を主張しない。

## 2. 照合：成立OrderLine（既存Domain・物理列）

[実OrderLine](../services/ec/src/main/java/com/netakiryosuke/ec/domain/entity/OrderLine.java) は `order_lines` の19属性を固定し、使用pt=配賦値引、配賦値引<=税込商品額、利用不可SKUの使用pt=0、税込商品額−配賦値引=請求額を構築時に保証する。既存OASの `OrderLine` には12の応答属性と、確定後のみ `shipmentLineId` がある。下表は既決の意味と、POに確認する応答名・可視化候補を分けたもの。**候補名をOASへ適用するのは設計承認後だけ。**

| 既存Domain属性（物理列） | 既存HTTP | 応答候補／意味 |
|---|---|---|
| orderId（order_id） | 親Order.id | 当該注文IDを明細にも返す候補。親と一致し、他注文を参照しない。 |
| lineId（line_id） | lineId | 永続注文明細IDを維持。Checkout/出荷明細のIDとは別役割。 |
| sourceCheckoutLineId（source_checkout_line_id） | なし | 元Checkout明細の固定参照を返す候補。同一注文元の参照のみ、Checkout APIへの新規アクセス権なし。 |
| skuId（sku_id） | skuId | 固定正本SKU IDを維持。 |
| commonCategoryId / categoryName（common_category_id/category_name） | なし | 注文時の会社共通分類snapshotを返す候補。EC販促分類や現在マスタで代用しない。 |
| skuName（sku_name） | name | 固定SKU名称。業務名 `skuName` に揃える候補（既存nameとの名称差のみ、商品名/現マスタの置換なし）。 |
| quantity（quantity） | quantity | 固定正数を維持。 |
| priceYen / priceType（price_yen/price_type） | なし | 採用時の販売単価と内税/外税区分。原価ではない。外税単価から成立済み請求額を再計算して返さない。 |
| adoptedPriceVersionId（adopted_price_version_id） | priceVersion | 採用価格版UUID。業務名に揃える候補。現行版を返さない。 |
| quoteTaxRateBps（quote_tax_rate_bps） | taxRateBps | 注文時見積税率bps。業務名に揃える候補。実出荷の確定税率と混同しない。0〜10000（Domain上限、現OASはMと不一致）。 |
| pointEarnAllowed / pointRedeemAllowed | 同名 | 当時の固定可否を維持。現在の会員資格／現マスタによる再判定ではない。 |
| pointRuleVersion（point_rule_version） | なし | 採用済みルール版コードを返す候補。正本UUIDへ変換しない、現在版で置換しない。 |
| grossAmount / usedPoints / chargeAmount | 同名 | 既存の固定税込商品額・使用pt・値引後税込請求額を維持。 |
| allocatedDiscount（allocated_discount） | usedPoints と同値 | 1pt=1円、実OrderLineで等価を保証。情報重複のため別の金額欄を必須にしない候補。名称上使用ptと配賦値引の意味を仕様に明記する。 |

**既存の非Domain項目**：`shipmentLineId` は同じ注文で唯一の確定ShipmentのPRODUCT明細を `source_order_line_id` から照合した参照。確定前null、送料なし、返品の `originalLineId` 用という既決契約をそのまま維持する（元注文IDと一致すると仮定しない）。専用Shipment集約の展開は行わない。既存 `taxAmount`（見積税額）はOrderLineに保存されていない。現行OASから勝手に除外・確定税額へ意味変更・現在マスタから再計算しない。出所と公開時点を§4で決める。

## 3. 照合：CheckoutLine（承認済みERD、実Domain未実装）

購入確認時の見積版に紐付く固定値。注文成立後の履歴、出荷税額とは別。現行OASの `CheckoutLine` は12項目。ERDの全23列を次に分類する。

| 物理列 | 既存HTTP | 応答候補／意味 |
|---|---|---|
| checkout_id / line_id / sku_id | 親Checkout.id / lineId / skuId | 当該Checkoutのみ。親IDも明細に返す候補（当該親と一致）。 |
| quantity | quantity | 見積対象の固定数量、既存値維持。 |
| cart_id / cart_line_version / product_version | なし | 元カート参照・版照合用の技術的由来。明細の顧客請求/商品属性ではないため既存の非公開を維持する候補。将来の別resourceへの権限付与なし。 |
| price_version_id / tax_version_id / point_rule_version | priceVersion / なし / なし | 採用版の業務snapshot。価格版の候補名 `priceVersionId`、税版 `taxVersionId`、ルール版 `pointRuleVersion` を返す候補。前二者は正本UUID、ルール版は既存コード。現在版で置換しない。 |
| unit_price_yen / price_type | なし | 見積時採用の販売単価・税区分を返す候補。原価を含まない。 |
| quote_tax_rate_bps | taxRateBps | 見積税率を明確化する候補名 `quoteTaxRateBps`、0〜10000。 |
| common_point_earn_allowed / common_point_redeem_allowed / ec_point_earn_allowed / ec_point_redeem_allowed | pointEarnAllowed / pointRedeemAllowed | 共通/EC個別の可否の4値がERDに存在。4つは非秘密の業務判断根拠、返却候補。既存2値は意味を推測して変更しない。最終可否の正本・組合せ、会員可否との違いを§4で確認。 |
| gross_yen / discount_yen / charge_yen | grossAmount / usedPoints / chargeAmount | 見積商品税込・値引・値引後請求額。1pt=1円の現契約の範囲で使用ptと値引額の情報重複を避ける候補（数量・固定値・額の関係は既存ルール）。 |
| tax_yen / net_yen / earned_points | taxAmount / なし / なし | 見積配賦額と付与見込。税抜 `netAmount`・付与見込 `estimatedEarnedPoints` を返す候補。実付与/出荷確定値と混同しない。 |

既存HTTP `name` は必須だがCheckoutLine物理列に名称がない。商品名称の出所・固定する時点・将来の表示契約を§4で確認する。現行レプリカから都度取得して見積の固定名称と称する、架空のsnapshot列を作る、order成立前にOrderLineを生成する等は行わない。

## 4. PO確認事項（既決業務ルールをここで変更しない）

1. **名称と閲覧範囲**：§2/3の非機密固定属性を既存認可内で返す案、明細親ID・元Checkout明細ID・分類snapshot・採用版の可視化、既存名称 `name/priceVersion/taxRateBps` のDomain寄せ（未実装契約の名称訂正）を採用するか。技術的カート由来・内部処理情報は非公開を維持する。BFF/個別APIとの互換性は差分設計で確認。
2. **Checkoutの名称と見積成立時点**：現行必須nameには物理列がない。再照会で表示すべきは固定表示名称か、現在の名称参照として明確に区別するか。固定名称なら既存保存先で保持できるかを確認し、必要な物理変更は別設計。REQUESTING等で見積未確定の場合の必須行/金額、OPEN以後に更新した見積の版・表示時点も既存設計に照合し、値欠損を0/架空名にしない。
3. **Orderの税額・税抜・付与見込の出所**：成立OrderLineにtax/net/earnedは保存されず、親既存API amountsには見積/確定tax/net/earnedが混在する。注文時に確認した見積をCheckoutの対応固定版から読む案と、出荷確定時の値を別欄／別resourceとして表す案はどこまで会員・スタッフの既存認可内で必要か。Checkout保持/削除・見積版凍結との整合も要確認。未確定nullと確定0を明確に区別する決定を得るまで、OASの必須値や税額意味は変更しない。現在マスタ再計算や確定Shipmentの値を注文時見積として代入しない。
4. **ポイント可否・版**：4つの共通/EC可否と既存2つの可否がいずれの固定判断を表すか、会員資格を混ぜない表示、付与見込と出荷確定付与の採用ルール版の扱いを#17/#60/#73/#76の確定範囲と照合。税変更時でも注文時見込ptが確定付与と同一と保証しない。何を固定するか・評価時点の明確化は別判断だが、付与契約や税計算式をここで変更しない。

## 5. 引継ぎ・検証ゲート

- #60（見積/税/値引/ポイント計算と取引明細）：採用価格・税率版・ルール版・税/税抜/付与見込と確定値の出所、bps上限0〜10000、既存金額整数安全上限。#73（Checkout）：名称/見積成立条件・再照会/版・所有者。#76（成立Order）：固定19属性/元Checkout版結合/出荷参照・注文amounts表示。#82（注文照会/BFF）：既承認レスポンス契約の画面整形、見積/確定の区別、他人参照拒否。#80/#318の出荷時確定契約は独立。実装を止めるのは未決HTTP・投影のみ、承認済みDomain/Application/Infrastructureは継続可能。
- PO承認後、OASと対象6操作の個別API例/定義、必要なERD/UCの差分を同じ設計PRで限定修正。既存request/path/権限/状態遷移・パラメータを維持。認可失敗で他Checkout/注文・出荷専用スタッフ属性・原価/外部操作情報を漏らさない負例。正規UUID、元行/親スナップショット一致、版競合・再送、未確定/確定0、税率跨ぎ・見積と確定の差、明細/送料/総額・pt配賦の整合、DTO重複なし、既存値の再評価/破壊更新なしを検証。
- 本候補は照合文書のみ。DB migration/実装/CI実行/業務Issue変更を伴わない。
