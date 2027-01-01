# ECバック 詳細設計候補：ユースケース・ApplicationService・API・ERD

[Issue #117](https://github.com/netakiryosuke/retail-commerce-platform/issues/117) ／ [API一覧](api/ec/README.md) ／ [OpenAPI](api/ec.openapi.json) ／ [物理データモデル・TX](EC_DATA_MODEL.md)

#15〜#19の業務設計および会員・商品・在庫・ポイント・模擬PSPの個別契約を前提とする。#18/#19、#116/#118/#119の未承認部分は候補であり、詳細契約承認後に業務実装。画面デザインは別。ECの業務正本は商品掲載/価格/値引、カート、Checkout/PaymentAttempt/Order、出荷、返品、証憑、EC配送先、外部支払手段参照・購入受付・Outbox。実在庫・会員・ポイント・共通商品/原価・PSPの正本は他基盤。分割出荷・取り寄せ・予約販売・WMS・第三者販売・実カード情報なし。

## 1. API・クラスの考え方

アクターの利用目的と公開ApplicationServiceのメソッドを原則一対一（68件）。同じ目的なら顧客/スタッフが同じUCを共有し、対象/状態/認可を区別する。HTTPは63操作。PATCHをサービスメソッドに振り分ける場合は同一Spring MVC mappingで入力内容を判定し、Java引数型でのrouting overloadは行わない。ApplicationServiceはDomainの責務（集約）で凝集し、各画面やCRUDのためだけにクラスを増やさない。RepositoryとApplicationServiceはDomainと意味のある値を返し、ControllerがHTTP表現に変換する。通常表示はBFFで整形するが、機微情報・公開前商品・他人の注文はAPIで認可を強制。Method Security＋SecurityContext内部の主体解決、DomainはJWT/Spring非依存。

顧客・匿名・スタッフ端末とSpring APIの間はBFF（直接アクセスなし）。顧客は顧客Realm token＋検証済みissuer/subjectから会員基盤の用途限定MemberIdentity照会、MemberEligibilityを最新確認して内部memberIdを得る。URL/bodyのmemberIdを信用しない。匿名閲覧・カートはstorefrontの用途限定M2M資格、スタッフはstaff Realm/audience、会員基盤は閉鎖用M2M。EC内の外部呼出しは各サービス用途別client Credential、EC受入状態・memberId・Checkout/Order IDも照合する。ロールごとのURLを設けず、役割による許可範囲をMethod Securityで区別。同じリソースGETのHTTP表現は公開商品に未公開価格・原価等を含めない。顧客一覧では配送PIIを不要に返さない。スタッフの注文/証憑/PIIアクセスは個別権限・対象ケース（退会者は確認済みcaseRef）と監査。外部認証・BFFの世代管理・Cookieは既存契約。

## 2. ユースケース図とメソッド

### 1. 商品掲載・価格・カテゴリ

```mermaid
flowchart LR
  C["顧客BFF（公開商品閲覧は匿名可）"]
  A["EC管理BFF／従業員"]
  subgraph E1["ECバック"]
    subgraph S00["EcProductApplicationService"]
      U01(["UC01 商品検索"])
      U02(["UC02 商品照会"])
      U03(["UC03 商品登録"])
      U04(["UC04 商品更新"])
      U05(["UC05 販売SKU追加"])
      U06(["UC06 販売SKU照会"])
      U07(["UC07 販売SKU更新"])
      U08(["UC08 販売SKU廃止"])
    end
    subgraph S01["EcPriceApplicationService"]
      U09(["UC09 EC価格版検索"])
      U10(["UC10 EC価格版登録"])
      U11(["UC11 EC価格版照会"])
      U12(["UC12 将来価格版更新"])
    end
    subgraph S02["EcCategoryApplicationService"]
      U13(["UC13 販促カテゴリ検索"])
      U14(["UC14 販促カテゴリ照会"])
      U15(["UC15 販促カテゴリ登録"])
      U16(["UC16 販促カテゴリ更新"])
      U17(["UC17 販促カテゴリ廃止"])
    end
    subgraph S03["CatalogImageApplicationService"]
      U18(["UC18 商品画像登録"])
      U19(["UC19 商品画像照会"])
    end
  end
  C --> U01 & U02 & U06 & U13 & U14
  A --> U01 & U02 & U03 & U04 & U05 & U06 & U07 & U08 & U09 & U10 & U11 & U12 & U13 & U14 & U15 & U16 & U17 & U18 & U19
```

| UC | ApplicationService | メソッド署名 | 責務 |
|---|---|---|---|
| 01 | EcProductApplicationService | Page<EcProduct> search(Optional<EcCategoryId> ecCategoryId, String ecProductName, Pageable pageable) | 顧客/匿名は公開・有効な商品だけ。スタッフは非公開を含む対象範囲。価格参考表示含む。 |
| 02 | EcProductApplicationService | EcProduct lookup(EcProductId ecProductId) | 掲載中の対象SKUと参考税込価格・販売可否、管理者は設定値。 |
| 03 | EcProductApplicationService | EcProduct register(EcProduct ecProduct, IdempotencyKey idempotencyKey) | マスタProduct存在を公開レプリカから照合。DRAFT作成。 |
| 04 | EcProductApplicationService | EcProduct update(EcProduct ecProduct, long expectedEcProductVersion, IdempotencyKey idempotencyKey) | 掲載・説明・代表SKU・カテゴリ・画像を許可属性のみ更新。 |
| 05 | EcProductApplicationService | EcSku addSku(EcProductId ecProductId, EcSku ecSku, IdempotencyKey idempotencyKey) | マスタSKUの所属と公開状態を確認、EC独自制約。 |
| 06 | EcProductApplicationService | EcSku lookupSku(EcProductId ecProductId, SkuId skuId) | 公開条件と所有リソース参照、単一SKU。 |
| 07 | EcProductApplicationService | EcSku updateSku(EcProductId ecProductId, EcSku ecSku, long expectedEcSkuVersion, IdempotencyKey idempotencyKey) | 販売停止、ポイント制約、画像。価格版は別リソース。 |
| 08 | EcProductApplicationService | void retireSku(EcProductId ecProductId, SkuId skuId, long expectedEcSkuVersion, IdempotencyKey idempotencyKey) | 代表SKU参照を解除して論理廃止。成立取引不変。 |
| 09 | EcPriceApplicationService | Page<EcPrice> search(EcProductId ecProductId, SkuId skuId, Optional<Instant> effectiveAt, Pageable pageable) | 管理向け価格版、期間、版。 |
| 10 | EcPriceApplicationService | EcPrice register(EcProductId ecProductId, SkuId skuId, EcPrice ecPrice, IdempotencyKey idempotencyKey) | 価格種別・開始/終了、期間非重複、将来予約。 |
| 11 | EcPriceApplicationService | EcPrice lookup(EcProductId ecProductId, SkuId skuId, EcPriceId ecPriceId) | SKU所属・価格版照会。 |
| 12 | EcPriceApplicationService | EcPrice updateFuture(EcProductId ecProductId, SkuId skuId, EcPrice ecPrice, long expectedEcPriceVersion, IdempotencyKey idempotencyKey) | 将来未適用版だけ修正、採用版破壊更新不可。 |
| 13 | EcCategoryApplicationService | Page<EcCategory> search(Optional<EcCategoryId> parentEcCategoryId, Pageable pageable) | EC独自カテゴリ、顧客は公開中のみ。 |
| 14 | EcCategoryApplicationService | EcCategory lookup(EcCategoryId ecCategoryId) | 単一カテゴリ、公開条件。 |
| 15 | EcCategoryApplicationService | EcCategory register(EcCategory ecCategory, IdempotencyKey idempotencyKey) | 親所属・循環拒否。 |
| 16 | EcCategoryApplicationService | EcCategory update(EcCategory ecCategory, long expectedEcCategoryVersion, IdempotencyKey idempotencyKey) | 親・表示順・公開状態。 |
| 17 | EcCategoryApplicationService | void retire(EcCategoryId ecCategoryId, long expectedEcCategoryVersion, IdempotencyKey idempotencyKey) | 参照中商品・子カテゴリがあれば拒否。 |
| 18 | CatalogImageApplicationService | CatalogImage register(ImageUpload imageUpload, IdempotencyKey idempotencyKey) | MIME/実データ/サイズ検証、ランダムID、永続storage。 |
| 19 | CatalogImageApplicationService | CatalogImage lookup(ImageId catalogImageId) | 画像管理と登録結果、未公開画像非公開。 |

### 2. カート・配送先・保存支払手段・購入受付・決済

```mermaid
flowchart LR
  G["匿名BFF＋カート能力証明"]
  C["顧客BFF（公開商品閲覧は匿名可）"]
  subgraph E2["ECバック"]
    subgraph S10["CartApplicationService"]
      U20(["UC20 カート作成"])
      U21(["UC21 カート照会"])
      U22(["UC22 商品追加"])
      U23(["UC23 カート明細照会"])
      U24(["UC24 数量変更"])
      U25(["UC25 商品除去"])
      U26(["UC26 匿名カート引継ぎ"])
      U27(["UC27 引継ぎ結果照会"])
    end
    subgraph S11["DeliveryAddressApplicationService"]
      U28(["UC28 配送先検索"])
      U29(["UC29 配送先登録"])
      U30(["UC30 配送先照会"])
      U31(["UC31 配送先更新"])
      U32(["UC32 配送先削除"])
    end
    subgraph S12["CustomerPaymentMethodApplicationService"]
      U33(["UC33 支払手段検索"])
      U34(["UC34 支払手段登録"])
      U35(["UC35 支払手段照会"])
      U36(["UC36 支払手段解除"])
    end
    subgraph S13["CheckoutApplicationService"]
      U37(["UC37 Checkout開始"])
      U38(["UC38 Checkout照会"])
      U39(["UC39 Checkout入力更新"])
      U40(["UC40 Checkout取消"])
      U41(["UC41 決済試行開始"])
      U42(["UC42 決済試行検索"])
      U43(["UC43 決済試行照会"])
    end
  end
  G --> U20 & U21 & U22 & U23 & U24 & U25
  C --> U20 & U21 & U22 & U23 & U24 & U25 & U26 & U27 & U28 & U29 & U30 & U31 & U32 & U33 & U34 & U35 & U36 & U37 & U38 & U39 & U40 & U41 & U42 & U43
```

| UC | ApplicationService | メソッド署名 | 責務 |
|---|---|---|---|
| 20 | CartApplicationService | Cart register(IdempotencyKey idempotencyKey) | 匿名はBFF資格＋カート保護参照、ログイン済みは本人会員。 |
| 21 | CartApplicationService | Cart lookup(CartId cartId) | 匿名能力証明/本人、価格と在庫は参考。 |
| 22 | CartApplicationService | CartItem addItem(CartId cartId, SkuId skuId, int quantity, long expectedCartVersion, IdempotencyKey idempotencyKey) | 数量と版、同SKUは加算、購入在庫引当なし。 |
| 23 | CartApplicationService | CartItem lookupItem(CartId cartId, SkuId skuId) | 同一カート所属、単一明細。 |
| 24 | CartApplicationService | CartItem updateItem(CartId cartId, SkuId skuId, int quantity, long expectedCartVersion, IdempotencyKey idempotencyKey) | 正数量/版、削除は別操作。 |
| 25 | CartApplicationService | void removeItem(CartId cartId, SkuId skuId, long expectedCartVersion, IdempotencyKey idempotencyKey) | カート版を更新、他人拒否。 |
| 26 | CartApplicationService | CartClaim claim(CartId cartId, IdempotencyKey idempotencyKey) | 証明持つ現在匿名カートをログイン本人へ引継ぎ。旧能力証明無効化。 |
| 27 | CartApplicationService | CartClaim lookupClaim(CartClaimId cartClaimId) | 本人、確定結果の照会。 |
| 28 | DeliveryAddressApplicationService | Page<DeliveryAddress> search(Pageable pageable) | 本人EC配送先のみ、会員住所は会員APIから候補として取得。 |
| 29 | DeliveryAddressApplicationService | DeliveryAddress register(DeliveryAddress deliveryAddress, IdempotencyKey idempotencyKey) | 本人のEC保存住所。退会受付との排他。 |
| 30 | DeliveryAddressApplicationService | DeliveryAddress lookup(DeliveryAddressId deliveryAddressId) | 本人所有の宛先。 |
| 31 | DeliveryAddressApplicationService | DeliveryAddress update(DeliveryAddress deliveryAddress, long expectedDeliveryAddressVersion, IdempotencyKey idempotencyKey) | 本人、注文snapshotに波及しない。 |
| 32 | DeliveryAddressApplicationService | void remove(DeliveryAddressId deliveryAddressId, long expectedDeliveryAddressVersion, IdempotencyKey idempotencyKey) | 本人保存先のみ、注文snapshot別保持。 |
| 33 | CustomerPaymentMethodApplicationService | Page<CustomerPaymentMethod> search(Pageable pageable) | 本人のPSP参照と表示用ブランド/模擬末尾、秘密なし。 |
| 34 | CustomerPaymentMethodApplicationService | CustomerPaymentMethod register(MockInstrumentCode mockInstrumentCode, IdempotencyKey idempotencyKey) | 模擬カードfixtureだけ。PSP顧客/手段参照を固定。 |
| 35 | CustomerPaymentMethodApplicationService | CustomerPaymentMethod lookup(PaymentMethodId paymentMethodId) | 本人所有、秘密情報なし。 |
| 36 | CustomerPaymentMethodApplicationService | void remove(PaymentMethodId paymentMethodId, IdempotencyKey idempotencyKey) | 本人の保存利用を停止、PSP無効化/追跡。元決済参照保持。 |
| 37 | CheckoutApplicationService | Checkout start(CartId cartId, List<SkuId> skuIds, IdempotencyKey idempotencyKey) | 本人資格・購入受付・固定明細、全SKU同期引当。未知は確認中。 |
| 38 | CheckoutApplicationService | Checkout lookup(CheckoutId checkoutId) | 本人、期限・見積もり・現在結果。終端の配送先はNULL。 |
| 39 | CheckoutApplicationService | Checkout update(Checkout checkout, long expectedCheckoutVersion, IdempotencyKey idempotencyKey) | 配送先/選択ポイントによる再見積もり。状態別取消は別UC。 |
| 40 | CheckoutApplicationService | Checkout cancel(CheckoutId checkoutId, long expectedCheckoutVersion, IdempotencyKey idempotencyKey) | 未成立で補償を永続化、終端確定時に配送先消去しカートに戻る。成立後はOrder取消。 |
| 41 | CheckoutApplicationService | PaymentAttempt pay(CheckoutId checkoutId, Optional<PaymentMethodId> paymentMethodId, long expectedCheckoutVersion, IdempotencyKey idempotencyKey) | 金額固定、PSP/pt予約/正式引当、Order原子成立/状態確認。 |
| 42 | CheckoutApplicationService | Page<PaymentAttempt> searchAttempts(CheckoutId checkoutId, Pageable pageable) | 本人の試行結果。 |
| 43 | CheckoutApplicationService | PaymentAttempt lookupAttempt(CheckoutId checkoutId, AttemptId paymentAttemptId) | 注文ID/確認中/結果、不明なら再請求不可。 |

### 3. 注文・出荷・返品・証憑

```mermaid
flowchart LR
  C["顧客BFF（公開商品閲覧は匿名可）"]
  A["EC管理BFF／従業員"]
  subgraph E3["ECバック"]
    subgraph S20["OrderApplicationService"]
      U44(["UC44 注文検索"])
      U45(["UC45 注文照会"])
      U46(["UC46 出荷準備開始"])
      U47(["UC47 注文取消"])
      U68(["UC68 配送完了記録"])
      U48(["UC48 出荷確定操作"])
      U49(["UC49 出荷結果照会"])
    end
    subgraph S21["OrderReturnApplicationService"]
      U50(["UC50 返品依頼検索"])
      U51(["UC51 返品依頼登録"])
      U52(["UC52 返品依頼照会"])
      U53(["UC53 現品検品・承認"])
      U54(["UC54 返品申請取消"])
    end
    subgraph S22["TransactionDocumentApplicationService"]
      U55(["UC55 取引証憑検索"])
      U56(["UC56 取引証憑照会"])
      U57(["UC57 取引証憑PDF取得"])
    end
  end
  C --> U44 & U45 & U47 & U50 & U51 & U52 & U54 & U55 & U56 & U57
  A --> U44 & U45 & U46 & U48 & U49 & U50 & U51 & U52 & U53 & U55 & U56 & U57 & U68
```

| UC | ApplicationService | メソッド署名 | 責務 |
|---|---|---|---|
| 44 | OrderApplicationService | Page<Order> search(Optional<OrderStatus> orderStatus, Optional<Instant> acceptedAtFrom, Optional<Instant> acceptedAtTo, Pageable pageable) | 本人/権限あるスタッフ、検索結果の個人情報限定。 |
| 45 | OrderApplicationService | Order lookup(OrderId orderId) | 本人/適切なスタッフ、元確定注文明細と確定出荷明細ID（返品入力用）。 |
| 46 | OrderApplicationService | Order prepareShipment(OrderId orderId, long expectedOrderVersion, IdempotencyKey idempotencyKey) | スタッフ権限、本人取消と排他。 |
| 47 | OrderApplicationService | Order cancel(OrderId orderId, long expectedOrderVersion, IdempotencyKey idempotencyKey) | 本人、準備前のみ。補償確定まで取消処理中。 |
| 68 | OrderApplicationService | Order completeDelivery(OrderId orderId, long expectedOrderVersion, IdempotencyKey idempotencyKey) | スタッフによる配送完了の記録（デモ手動確認）、注文受付完了、退会競合 |
| 48 | OrderApplicationService | Shipment ship(OrderId orderId, long expectedOrderVersion, IdempotencyKey idempotencyKey) | 固定顧客総額、税・capture/在庫確保、Outbox一括。 |
| 49 | OrderApplicationService | Shipment lookupShipment(ShipmentId shipmentId) | 出荷確定/処理中/支払注意、再送照会。 |
| 50 | OrderReturnApplicationService | Page<OrderReturn> search(Optional<OrderId> orderId, Optional<ReturnStatus> returnStatus, Pageable pageable) | 本人/スタッフ、受付/返金状態。独立返品取引として注文IDで検索でき、スタッフは複数注文を横断するためトップレベル `/order-returns` を使用する。 |
| 51 | OrderReturnApplicationService | OrderReturn register(OrderId orderId, List<OrderReturnLine> orderReturnLines, String returnReason, Optional<VerifiedCaseReference> verifiedCaseReference, IdempotencyKey idempotencyKey) | 本人14日内、スタッフ例外は確認済みケース必須。注文照会で取得したshipmentLineIdをoriginalLineIdとして受け、同注文の確定出荷PRODUCT行の所属・数量排他。 |
| 52 | OrderReturnApplicationService | OrderReturn lookup(ReturnId returnId) | 本人/権限・ケース、状態・明細。 |
| 53 | OrderReturnApplicationService | OrderReturn inspect(ReturnId returnId, List<InspectedOrderReturnLine> inspectedOrderReturnLines, String reasonCode, long expectedOrderReturnVersion, IdempotencyKey idempotencyKey) | スタッフ検品、承認・一部・却下、返金と再入庫操作を固定。 |
| 54 | OrderReturnApplicationService | OrderReturn cancel(ReturnId returnId, long expectedOrderReturnVersion, IdempotencyKey idempotencyKey) | 本人、検品承認/金融開始前のみ。 |
| 55 | TransactionDocumentApplicationService | Page<TransactionDocument> search(OrderId orderId, Pageable pageable) | 元領収書・返金明細、本人/確認済み窓口。 |
| 56 | TransactionDocumentApplicationService | TransactionDocument lookup(DocumentId documentId) | 発行状態・不変番号・対象認可。 |
| 57 | TransactionDocumentApplicationService | DocumentContent download(DocumentId documentId) | 発行済原本、非公開ストレージ、BFF中継。 |

### 4. 退会連携・復旧・個人情報保全

```mermaid
flowchart LR
  M["会員基盤M2M"]
  P["ポイント基盤M2M"]
  A["EC管理BFF／従業員"]
  subgraph E4["ECバック"]
    subgraph S30["MemberTransactionClosureApplicationService"]
      U58(["UC58 取引受付閉鎖準備"])
      U59(["UC59 取引受付閉鎖照会"])
      U60(["UC60 取引受付閉鎖確定"])
      U61(["UC61 取引受付閉鎖準備取消"])
    end
    subgraph S31["RecoveryApplicationService"]
      U62(["UC62 復旧対象検索"])
      U63(["UC63 復旧対象照会"])
      U64(["UC64 手動復旧再試行"])
      U65(["UC65 再試行状態照会"])
    end
    subgraph S32["PrivacyErasureApplicationService"]
      U66(["UC66 個別削除要請記録"])
      U67(["UC67 個別削除結果照会"])
    end
  end
  M --> U58 & U59 & U60 & U61
  P --> U59
  A --> U62 & U63 & U64 & U65 & U66 & U67
```

| UC | ApplicationService | メソッド署名 | 責務 |
|---|---|---|---|
| 58 | MemberTransactionClosureApplicationService | MemberTransactionClosure prepare(WithdrawalRequestId withdrawalRequestId, MemberId memberId, IdempotencyKey idempotencyKey) | 会員基盤M2M、同会員の未完了取引競合を排他。 |
| 59 | MemberTransactionClosureApplicationService | MemberTransactionClosure lookup(WithdrawalRequestId withdrawalRequestId) | 会員M2M、同一退会依頼結果/静穏参照。ポイントM2Mは静穏確認専用、個人情報なし。 |
| 60 | MemberTransactionClosureApplicationService | MemberTransactionClosure commit(WithdrawalRequestId withdrawalRequestId, IdempotencyKey idempotencyKey) | 旧会員の恒久新規購入拒否、カード/住所削除を追跡。 |
| 61 | MemberTransactionClosureApplicationService | MemberTransactionClosure abort(WithdrawalRequestId withdrawalRequestId, IdempotencyKey idempotencyKey) | 未確定準備の取消のみ。確定後の復活不可。 |
| 62 | RecoveryApplicationService | Page<RecoveryOperation> search(RecoveryStatus recoveryStatus, Pageable pageable) | 運用専用、個人情報/生token非公開。 |
| 63 | RecoveryApplicationService | RecoveryOperation lookup(OperationId operationId) | 操作正本状態、結果不明/次回追跡。 |
| 64 | RecoveryApplicationService | RecoveryReplay retry(OperationId operationId, VerifiedCaseReference verifiedCaseReference, String reasonCode, IdempotencyKey idempotencyKey) | 権限/MFA、確認済み運用ケース参照と対象照合・監査保存、元の外部冪等キーを維持、任意状態書換なし。 |
| 65 | RecoveryApplicationService | RecoveryReplay lookupReplay(ReplayId replayId) | 再投入結果と業務成功を区別。 |
| 66 | PrivacyErasureApplicationService | PrivacyErasureCase register(OrderId orderId, VerifiedCaseReference verifiedCaseReference, String reasonCode, IdempotencyKey idempotencyKey) | 資格ある窓口、本人確認・保全を再評価、必要範囲だけマスク。 |
| 67 | PrivacyErasureApplicationService | PrivacyErasureCase lookup(ErasureCaseId erasureCaseId) | 検索結果に消去済みPIIなし、監査状態。 |

匿名カート引継ぎの流れと復旧対象の具体例は [EC_DATA_MODEL.md](EC_DATA_MODEL.md) を参照する。SKUは商品マスタの一意なSkuIdをそのまま使い、EcSkuはEC固有の掲載・販売属性モデルであり、新たなSKU識別体系ではない。EcProductId・EcCategoryIdはEC固有、共通商品マスタのProductId・CategoryIdとは区別。親IDを指定するAPI/Serviceでは親子所属を検証する。仮引数の命名も情報を落とさず、型のEC境界や対象リソースを明確にする。

### 復旧操作レスポンスのDomain対応（#250・PO設計レビュー候補）

RecoveryOperationは承認済みUC62/63の業務モデル（現時点は未実装）であり、[EC_PHYSICAL_ERD.md](EC_PHYSICAL_ERD.md) の `ec_operations` を正本とする。管理スタッフの既存 `recovery.read`・対象/actor認可を確認した検索と単一照会の応答に限り、下記業務属性の追加を提案する。UC64/65の再試行・ケース参照・監査・MFAや既存request、scope、外部連携、業務状態、UC署名、ERD/DDLを変更しない。承認前にPresentationを確定しない。

| 属性 | 対応と提案 |
|---|---|
| checkoutId / orderId / returnId / closureRequestId | 対象の `checkout_id` / `order_id` / `return_id` / `closure_request_id` に対応するcanonical UUID、各キー必須・該当なしはnull。操作対象の照合に必要な業務IDであり、他の関連リソース詳細を取得する権限は付与しない。いずれか一つだけと仮定しない。 |
| version | `ec_operations.version` に対応する既存状態版（非負のJSON安全整数）。再確認時に同じ操作の状態変化を区別するが任意操作権・If-Match/再試行requestの追加はしない。 |
| resultRef（要PO確認） | `ec_operations.result_ref` は成功/失敗/upload/通知も扱う内部の可変長結果参照であり、値種別の契約が未確定。**DBの生値を返さない。** 候補は、当該操作で確定・確認済みかつ既存認可範囲で公開可能と判断したEC内部の業務結果リソースIDだけをcanonical UUIDとして返す必須nullable属性。結果未観測、非該当、外部/機微な参照、許可できない種別はnull。結果IDがあること自体を操作成功の証明にせず、状態と併せて判断する。kindごとに公開可能なEC結果IDと参照元を明示合意するまで実装不可。 |

結果参照の許可値について、例として注文形成で正本注文ID、出荷/返品処理でEC内部の確定出荷/返品リソースIDが既存操作結果に固定されていると確認できる場合に限定する案。外部PSP取引ID・外部冪等キー・アップロードobject/storage key・通知識別子・任意外部文字列をそのまま返さない（UUID形式だけで許可しない）。EC内部の安全な結果リソースがないoperationはnullとする。この種別の選択・UUID限定/nullableはPO確認事項であり、物理 `result_ref VARCHAR(200)` を変更しない。

操作の存在・関連IDを顧客/匿名・別スタッフ権限・別対象に漏らさない。既存の運用スタッフ専用scopeと対象検証をAPIで行い、拒否は既存403/404。検索の対象/actor認可はページング・総件数の算出前に適用し、認可外の操作の存在を件数からも漏らさない。各非null対象IDと結果IDは当該操作の正本所属・対象権限に照合し、特に退会閉鎖依頼の参照と関連会員情報の権限を独立に確認する。開示できない対象を含む操作は既存の対象認可契約に従って非公開とし、対象IDの存在だけで別リソースへの照会権を付与しない。既存 `lastErrorCode` は許可済みの安全な分類コードのみ（該当なしはnull）とし、外部応答、例外メッセージ、生のエラー文字列、PII/秘密をそのまま転記しない。client_scope/内部operation namespace、idem_key_hash/input_digest、external_idempotency_key、lease_id/lease_until、内部ロック・生token/秘密、PIIを返さない。操作に固定されたverified_case_referenceは既存のRecoveryReplayの監査用応答とUC64/65の契約を維持し、RecoveryOperationへの追加は本候補の対象外（別途運用上の必要性を確認）。これらの省略は秘匿・認可・内部処理のためであり、画面都合ではない。通常業務属性だけを認可後に返し、ApplicationService/Repositoryに画面別DTOを作らない。

検証候補：検索/照会の共通schema、対象IDの複数/該当なし、読み取りの版差、状態UNKNOWN時の未観測参照null、認められた確定参照と、外部/secret/内部保存キーや未承認kindの結果ref非公開、対象外スタッフ/顧客/匿名の拒否、ページ境界を跨ぐ対象認可と総件数の非露出、個々の対象/結果IDの正本所属・権限不一致（退会閉鎖依頼を含む）の拒否、安全分類外のエラー文字列・内部digest/leaseのJSON非出力。状態遷移・再試行・既存スコープは不変。Markdown/OpenAPIを同期。

## 3. API・トランザクション共通契約

GETは副作用を持たず、Page=0始まりsize上限100と安定順。POST作成201/Location、外部結果確認中は202/Location（Checkout・PaymentAttempt・Shipment等）、GET/PATCH200、DELETE204論理削除。全変更にIdempotency-Key、版管理する更新はIf-Match（強いETag）。同じ主体・操作キー・正規化入力digestだけ同一結果を再取得。同一キー異なる入力409、版不一致412、未知結果は503/202を明確に区別し、再送は同じ業務キー。情報開示不能404、認証401、権限403、形式400、業務入力422、依存障害503。スタッフの金額・個人情報・返金・復旧・調整はMFA・理由・監査。必要な場合に複数scopeをANDで確認。JSON Merge Patchの更新可能フィールドを明示、PUT旧リソース全置換や任意状態書換なし。

HTTP操作の細目は[各API定義書](api/ec/README.md)、物理ERD・TX・不変条件は[EC_DATA_MODEL.md](EC_DATA_MODEL.md)、カラム名・物理型の各図は[EC_PHYSICAL_ERD.md](EC_PHYSICAL_ERD.md)。
