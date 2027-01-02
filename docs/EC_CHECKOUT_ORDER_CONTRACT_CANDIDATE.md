# #250 Checkout／成立注文 API・ERD具体化候補

**PL（Dot）｜設計レビュー候補。主契約未変更・実装不可。**
基準 `main 6d703b194f7beccbe8ba9f84717a554b78d0573f`。#450 `09e648e2dce82bbdcab187e12563b2b0102ced40` 自体は未マージ。[PO 1・2・4](https://github.com/netakiryosuke/retail-commerce-platform/pull/450#issuecomment-8308264766)・[PO 3](https://github.com/netakiryosuke/retail-commerce-platform/pull/450#issuecomment-8308318334) だけを合意根拠とし、HTTP/Domain名・固定名称・既決税契約・ANDを具体化する。業務正本は [#16 §7](ORDER_PAYMENT_SHIPMENT.md#7-固定した注文金額と税の改定またぎ)、[#17](POINT_LIFECYCLE.md)、[UC](EC_API_ERD_USECASES.md)、[論理](EC_DATA_MODEL.md)、[物理ERD](EC_PHYSICAL_ERD.md)、[OAS](api/ec.openapi.json)、実OrderLine/PriceType。既存#318の未承認部分を前提にしない。

## 1. API定義（変更される成功応答の範囲）

| 操作 | UC | 成功status | 権限 | 応答 |
|---|---|---|---|---|
| POST /checkouts | 37 | 201/202 | customer.checkout | Checkout |
| GET /checkouts/{checkoutId} | 38 | 200 | customer.checkout | Checkout |
| PATCH /checkouts/{checkoutId} | 39/40 | 200/202 | customer.checkout | Checkout |
| GET /orders | 44 | 200 | order.read | OrderPage（content: Order） |
| GET /orders/{orderId} | 45 | 200 | order.read | Order |
| PATCH /orders/{orderId} | 46/47/68 | 200/202 | order.transition＋既存状態別権限 | Order |

Path/verb/status/Location/ETag/If-Match/Idempotency-Key/依頼body/エラー/状態遷移・既存認可は変更しない。PaymentAttempt/Shipment/Returnなど別resourceの契約は変更しない。UCの既存メソッド・戻り型 Checkout, Order, Page<Order> を維持（ControllerのHTTP表現で期限/認可/派生参照を表現）。RepositoryのDomain復元責務維持、表示都合のLookup/DTOをアプリ層・Repositoryに置かない。

[機械読取可能なOAS差分候補・実例](EC_CHECKOUT_ORDER_CONTRACT_CANDIDATE.json) は、正本の components.schemas の4要素を置換（Checkout/CheckoutLine/Order/OrderLine）、3要素を追加（FixedAmounts/QuoteAmounts/ConfirmedAmounts）。既存OrderPageの参照はそのまま。全6操作の例は当該schemaに合わせて次段で正本・個別API Markdownを同期する。ここでは候補JSONのため正本の既存例と併存しない。

### 1.1 Checkout（#60/#73）

- lineId/skuId/quantityなど既存属性に加え、checkoutId、commonCategoryId/categoryName/skuName、priceYen/priceType、priceVersionId/taxVersionId、quoteTaxRateBps、pointRuleVersion、共通/EC各付与・利用可否4値、ANDの最終2値、allocatedDiscountを返す。name/priceVersion/taxRateBpsを業務名に置換。ERDのunit_price_yenはDomain候補priceYen、価格版はCheckoutのprice_version_idに対応。価格区分は実PriceType INCLUSIVE/EXCLUSIVE。
- 点数と円の1:1により usedPoints=allocatedDiscount。両業務属性を返すがBFFは画面で重複表示しない。割引は商品行にのみ配賦、chargeAmount = grossAmount - allocatedDiscount。AND可否はSKUとしての固定可否であり本会員の資格や予約成功を意味しない。
- quoteAmounts（taxAmount/netAmount/estimatedEarnedPoints）は各行と親の見積版固定値。親amountsはgrossAmount, pointDiscountAmount, shippingAmount, chargeAmountのみ。税抜・税・付与は見積欄、送料は親amountsのみ。親 tax/net は送料込み、付与は商品のみ。親合計から商品明細の合計を引いた税/税抜は送料由来。丸めと配賦は#16/#17を維持。
- 見積版がまだ確定していない状態でも選択済みlines 1..100（checkoutId/lineId/skuId/quantity）は返す。quoteVersion/amounts/quoteAmountsと、各行の選択4属性以外の見積由来属性（名称・分類・価格・税・可否・版・金額等）を全て同時にnullとする。見積版が存在するなら全て非null。OPEN/PROCESSING/FINALIZING/COMPLETEDは固定見積必須。REQUESTING、未成立終端は見積版の有無で分岐。OAS oneOf/条件付きitemsで親と全明細の見積有無を拘束し、0/空配列/現在マスタで補わない。状態だけでは見積の有無を推定しない。親ID・明細数量/金額整合・AND等の行間/値比較はDomain検証。
- 見積版の取得/更新が成立したローカルTXの価格・分類・SKU名称・4可否・版を保存し、照会で現マスタ変更を反映しない。OPENの配送先/pt再見積で更新できるのは#16の既存範囲のみ。名称/価格の差を再提示する条件・未成立時の版保存方式は§3。不明結果で版を勝手に進めない。#60の共通/EC各4可否と対応商品/EC/価格/税/付与ルール版は同一見積版を形成する一貫したsnapshotとして取得・保存する。どれか欠損・鮮度異常・版不整合なら新規固定見積の成立を止める。一部だけ現マスタ/古い可否/許可デフォルトへfallbackしない。既存固定版の照会は保存済snapshotのみ、再見積成立まで旧版を現在版として確定しない。

### 1.2 成立Order（#76/#82）

- OrderLine実19属性を全部返す（orderId/lineId/sourceCheckoutLineId/skuId/commonCategoryId/categoryName/skuName/quantity/priceYen/priceType/adoptedPriceVersionId/quoteTaxRateBps/pointEarnAllowed/pointRedeemAllowed/pointRuleVersion/grossAmount/usedPoints/allocatedDiscount/chargeAmount）。name/priceVersion/taxRateBpsは業務名へ。sourceCheckoutLineIdは元注文内の参照のみ、別Checkoutの取得権限を与えない。
- OrderLineの quoteAmounts はDomainの保存列と称さず、当該Orderの元Checkout固定版・元行から復元する業務見積値。親QuoteAmountsは元Checkout親固定集計と商品行earned_points合計。参照が失われた場合は不整合として扱い0や現在マスタで補わない。
- Order.amountsは固定顧客請求・値引・税込商品額・税込送料。親/行の quoteAmounts は成立後不変。confirmedAmounts は同注文唯一の CONFIRMED Shipment の認可済み確定税額・税抜額・付与確定数。行では確定税率も返す。確定前はnull、確定0は整数0。SHIPPED/DELIVEREDでは親confirmedAmountsと全行confirmedAmounts/shipmentLineIdが必須非null、他の注文状態では全てnullとする（OAS if/then/elseと行の相関制約）。元注文/出荷行ID所属と金額合計はDomain検証。ポイント台帳非同期反映の完了を意味しない。元見積税率とは別、確定税率は現在税率で再計算しない。
- shipmentLineId は元出荷確定の商品行のみ（同注文、source_order_line_id一致）。確定前null。送料行はOrder.linesに混入せず、返品APIのoriginalLineIdには既存shipmentLineIdを使う。送料行の未承認ルール版/null方針をこの案で変更しない。
- この案は既存Orderの見積/確定混同項目を分離した業務内訳のみ（注文照会権限で許可済み相当）。専用Shipmentの操作者・操作日・外部キー・送料明細そのものを返さない。スタッフの出荷権限・対象範囲と独立。注文検索の配送PII制限は変更しない（既存OAS一覧例に配送先がある点は修正承認範囲外として別追跡）。
- 技術的カート参照/内部版照合/ハッシュ/lease/PSP認可ID・予約キー・原価・他会員参照・監査主体は出さない。権限/対象Owner不一致は既存401/403/404、他注文の行の推測不可。BFFは画面表示のみ整形、表示非公開をBackend認可の代用にしない。

## 2. 必要なERD/UC差分候補（DDL変更ではない）

| 表 | 最小候補 | 根拠・制約 |
|---|---|---|
| checkout_lines | common_category_id UUID, category_name VARCHAR(200), sku_name VARCHAR(200) を追加する設計 | 見積版の共通分類/名称snapshotと成立OrderLineへの転記元。既存OrderLine長・Unicode規約準拠。固定見積時必須。 |
| checkouts | quote_id/quote_version、固定額の有無を一体化する制約案 | REQUESTING/未成立終端の見積なしは全てNULL。見積ありは全額必須。requested_points/受付状態版と見積版を区別。親付与見込は行 earned_points 合計、列を追加しない。 |
| checkout_lines | 見積なし時の既存価格版/税版/価格/可否/各額/名称の未確定保存方式は§3 | 選択SKU/数量と元カート照合の情報は保存。架空の名前や0で可否・金額の欠損を隠さない。 |
| ec_orders / payment_attempts / checkouts | 既存一意checkout_id/attempt_id/quote_id/quote_versionで最終見積照合・凍結 | Order成立TXで採用AttemptとCheckout版一致を検証し以後変更不可。見積値は元固定版から読む。見積列複製を増やさない。 |
| order_lines | 既存19列維持 | 同一元CheckoutのlineIdと照合、名称/分類/価格版/税率/AND可否/pt/額を転記。4可否根拠と適用版は#60に従い当該成立注文の元Checkout固定版に結び付けて保持し、Orderは確定AND2値。保持期間が不足する場合は§3のOrder側不変snapshotに4可否・適用版も同時保存する（候補・名称未決）。 |
| order_shipments / shipment_lines | 変更なし | 現在のCONFIRMED Shipmentの正本値だけ使用。 |

既存UC37 start / 38 lookup / 39 updateで固定見積の有無・snapshot整合を復元、UC41 payで選択版・明細を固定、Order成立TXで参照と値を保証。UC44/45/46/47/68のOrder戻り値はOrder Domain、既存ApplicationServiceが当該注文の固定見積/確定出荷内訳の復元を責任範囲内で行う案。完全な集約/VO型は未実装のため本案で実装済みと扱わない。既存署名に変更なし、DBの新規DDL/POM/台帳/実環境変更なし。

## 3. 別の業務判断・未決（勝手に確定しない）

1. 元CheckoutをOrderの参照期間中保持することが必要。既存Checkout終端配送snapshot消去は維持する。Checkout本体の保持/削除期限がOrder履歴と不一致なら、同一成立TXに不変の見積snapshotをOrder側へ保存する別案が必要。このfallbackは見積税/税抜/pt・名称/分類だけでなく#60の四つの共通/EC可否と対応適用版をまとめて保存し、確定明細の根拠を失わない。現マスタや別見積版へのfallbackは禁止。保持期限/消去ポリシー確定前に物理実装しない。過去全見積版の長期履歴まで要求するものではない。
2. REQUESTINGで見積なしの場合のDB形態は (a) 選択行を保ち見積列を条件付きNULL、(b) 選択と固定見積を分ける。既存checkouts/checkout_linesの最少変更候補は(a)だが、OPEN前の見積確定タイミング、終端での保持/削除、OPEN再見積時の名称・分類更新と旧版の履歴保持要否、見積ID/版遷移を確認し、無断でDB制約を確定しない。HTTPは両方式とも選択済み行のID/数量を返し、未確定見積属性だけnullとして表現できる。
3. 注文見積/確定税内訳の法的適用時点・経過措置・確定不足時の処理は#16の既決ルール維持。照会だけで出荷税を確定させない。付与採用版の不足を現在版で補完しない。

## 4. POレビュー単位（先に未決判断を確認してから正本反映）

- A: #60/#73 Checkout見積、名称、版、4可否・AND、null条件。関連ERD/UC37-41と3 Checkout操作の例/定義/OASを同時更新。Order変更なし。
- B: #76/#82 Order固定情報＋元見積/出荷確定の参照。Aの確定最終版に依存。UC44/45/46/47/68/3 Order操作のOASと例、固定版保持方針。専用Shipment/Return契約変更なし。
- どちらも承認後に正本+API個別Markdown+ERD/UC差分を反映する設計PRに分割。本候補JSONは機械読取可能な置換定義・例のみ。旧OAS例を勝手に書き換えず、確定税・保持判断も再オープンしない。#250から既存Issueへ割当て、未承認実装をゲートする。

## 5. 検証例

| 状況 | 固定税込/送料/使用pt/請求 | 見積 税/税抜/付与 | 確定 税/税抜/付与 |
|---|---|---|---|
| REQUESTING 見積なし（選択SKU/数量は返す） | null | null | 非対象 |
| 外税100円、注文時8%、送料0、ポイント利用0 | 108/0/0/108 | 8/100/1 | null |
| 同一注文、出荷時1%（経過措置対象外の仮例） | 108/0/0/108 | 8/100/1 | 1/107/1 |

同一明細の名称・分類・価格・採用版/AND・顧客請求固定、quoteTaxRateBps=800, confirmed taxRateBps=100。使用不可（common=true, EC=false）と会員資格を混同しない。別注文のshipment/Checkout参照拒否、内部キー/原価非公開、tax rate 10001拒否、UUID形式とM上限、合計配賦/送料別/確定前nullと0、版競合・再送、税率跨ぎ、固定値再評価なしを必須の後続統合試験とする。候補JSONの5正例とOPEN全null・REQUESTING部分null/選択欠落・OPEN未確定明細・注文状態に反する出荷確定親/行/ID・税率上限/未知秘密項目の12負例、固定請求・税合計・ANDの3整合チェックを、現行main schemaへ候補schemaをメモリ上で重ね、oneOf/if/then/elseにも対応する簡易validatorで20/20確認。負例はcandidate JSON内に分離して記録した。正式OAS lint、HTTP実機、DB/TX、マイグレーションは未実施（設計候補のみ）。
