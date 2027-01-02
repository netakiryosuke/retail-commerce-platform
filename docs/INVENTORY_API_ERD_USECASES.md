# 在庫基盤 詳細設計候補：API・ERD・ユースケース

[Issue #118](https://github.com/netakiryosuke/retail-commerce-platform/issues/118) ／ [#15 商品・在庫](PRODUCT_PRICE_TAX_INVENTORY.md) ／ [#16 注文・決済](ORDER_PAYMENT_SHIPMENT.md) ／ [API定義一覧](api/inventory/README.md) ／ [OpenAPI](api/inventory.openapi.json)

#18の返品業務合意と整合し、同Issueの正式承認後に業務実装開始。EC販売用SKU単一在庫プール。店舗・倉庫・入荷連携、分割出荷、取り寄せは対象外。商品マスタはSKUの正本、在庫基盤は数量/引当/出荷取引の正本、ECはCheckout/注文/返品の正本。ブラウザからSpring APIへ直接接続しない。既存EC管理BFF、EC backendから用途別認証。独立DB、サービス間DB横断参照/FK禁止。

## 1. ユースケースとApplicationService

```mermaid
flowchart LR
  A["在庫管理スタッフ"]
  E["EC backend"]
  subgraph I["在庫基盤"]
    subgraph S["在庫サービス / InventoryApplicationService"]
      U01(["UC01 在庫検索"])
      U02(["UC02 在庫照会"])
      U03(["UC03 SKU在庫登録"])
      U04(["UC04 販売可能数検索"])
      U05(["UC05 調整履歴検索"])
      U06(["UC06 調整履歴照会"])
      U07(["UC07 入荷・在庫調整"])
    end
    subgraph R["引当サービス / InventoryReservationApplicationService"]
      U08(["UC08 一括一時引当"])
      U09(["UC09 引当検索"])
      U10(["UC10 引当照会"])
      U11(["UC11 期限延長"])
      U12(["UC12 延長結果照会"])
      U13(["UC13 正式引当"])
      U14(["UC14 引当解除"])
      U15(["UC15 一括出荷"])
      U16(["UC16 出荷結果照会"])
    end
    subgraph V["返品入庫サービス / InventoryReturnApplicationService"]
      U17(["UC17 再販可能返品入庫"])
      U18(["UC18 返品入庫結果照会"])
    end
  end
  A --> U01 & U02 & U03 & U05 & U06 & U07
  E --> U04 & U08 & U09 & U10 & U11 & U12 & U13 & U14 & U15 & U16 & U17 & U18
```

各UCと公開業務メソッドを原則一対一。SKU残高・在庫調整はInventory集約、全SKU引当と一括出荷はInventoryReservation集約、出荷済み数量に対する返品入庫はInventoryReturn集約。複数集約の残高・履歴更新を単一DB TXで排他するApplicationService。Method Security＋SecurityContextから主体を取得、認証済issuer/aud/client/role/対象用途の検証、DomainはSpring/JWT非依存。Repository/ApplicationServiceはDomainと意味のある値を返す。ControllerはAPI表現変換、JSON Merge Patchの許可入力を検証。BFFでの通常の整形と、APIでの権限境界を混同しない。

| UC | ApplicationService / Java署名案 | 責務 |
|---|---|---|
| 01 | InventoryApplicationService / Page<Inventory> search(Optional<SkuId> skuId, Pageable pageable) | スタッフの残高・有効引当検索 |
| 02 | 同上 / Inventory lookup(SkuId skuId) | 単一SKU残高・有効引当・版 |
| 03 | 同上 / Inventory register(ProductId productId, SkuId skuId, IdempotencyKey idempotencyKey) | 商品マスタに存在するSKUをゼロ残高で登録、一意 |
| 04 | 同上 / List<InventoryAvailability> searchAvailabilities(List<SkuId> skuIds) | EC M2Mへ最大100 SKU、販売可能数のみ（派生Domain値） |
| 05 | 同上 / Page<InventoryAdjustment> searchAdjustments(Optional<SkuId> skuId, Optional<Instant> fromOccurredAt, Optional<Instant> toOccurredAt, Pageable pageable) | スタッフ監査履歴検索 |
| 06 | 同上 / InventoryAdjustment lookupAdjustment(AdjustmentId adjustmentId) | スタッフ単一履歴 |
| 07 | 同上 / InventoryAdjustment adjust(SkuId skuId, long quantityDelta, InventoryAdjustmentKind adjustmentKind, String reasonCode, IdempotencyKey idempotencyKey) | 入荷/実棚調整、操作者/MFA、利用可能数量を下回らない |
| 08 | InventoryReservationApplicationService / InventoryReservation reserve(CheckoutId checkoutId, List<InventoryReservationLine> reservationLines, IdempotencyKey idempotencyKey) | 同期全SKU引当、15分、同じCheckoutへの二重引当防止 |
| 09 | 同上 / List<InventoryReservation> search(CheckoutId checkoutId) | 正確なCheckoutの応答喪失時検索（最大1件） |
| 10 | 同上 / InventoryReservation lookup(ReservationId reservationId) | 有効期限評価済み状態照会 |
| 11 | 同上 / InventoryReservationExtension extend(ReservationId reservationId, AttemptId paymentAttemptId, IdempotencyKey idempotencyKey) | Heldのみ、残り5分確保・上限20分、操作結果の固定 |
| 12 | 同上 / InventoryReservationExtension lookupExtension(ExtensionId extensionId) | 延長操作結果照会 |
| 13 | 同上 / InventoryReservation commit(ReservationId reservationId, OrderId orderId, IdempotencyKey idempotencyKey) | 有効Heldから正式引当、候補注文ID固定 |
| 14 | 同上 / InventoryReservation release(ReservationId reservationId, ReleaseReason releaseReason, Optional<OrderId> orderId, IdempotencyKey idempotencyKey) | ECが確定した未成立補償/注文取消のみ、二重解放防止 |
| 15 | 同上 / InventoryShipment ship(ShipmentId shipmentId, ReservationId reservationId, OrderId orderId, IdempotencyKey idempotencyKey) | 正式引当全SKU出荷、一括減数、immutable shipment |
| 16 | 同上 / InventoryShipment lookupShipment(ShipmentId shipmentId) | 出荷応答喪失時の結果照会 |
| 17 | InventoryReturnApplicationService / InventoryReturn receive(ReturnId returnId, ShipmentId originalShipmentId, List<InventoryReturnLine> returnLines, IdempotencyKey idempotencyKey) | 再販可能・受領済み数量のみ、元出荷と累積上限を照合して実在庫加算 |
| 18 | 同上 / InventoryReturn lookup(ReturnId returnId) | 入庫応答喪失時の結果照会 |

在庫登録時の商品SKU存在確認は用途限定商品マスタAPI GET /products/{productId}/skus/{skuId}（承認済み#116のSKU照会に用途限定の inventory.product.read M2M権限、原価/価格管理権限なし）をDB TX外で実施。登録入力のproductIdはSKUの所属照合用で、在庫の正本キーはSKU IDのみ。未知・所属不一致SKUには登録不可、販売可否自体はECが商品マスタの最新公開情報・掲載状態を検証。登録済みSKUの在庫を商品廃止で破壊しない。ECが指定するcheckout/order/shipment/return IDは認可されたEC backendの永続参照。顧客データ・価格・原価は保持しない。

### 1.1 在庫DomainとHTTP表現（#250）

UC01〜03の `Inventory` は `skuId`, `onHand`, `effectiveReserved`, `version`, `updatedAt`, `evaluatedAt` を持つ在庫スナップショットとし、`available()` は同じ評価から計算する。`updatedAt` は `inventory_balances.updated_at`（残高更新時刻）、`evaluatedAt` は有効引当を集計するサーバーの単一評価時刻。後者は永続列を設けず、同一読取スナップショットの全行で共通、登録時はサーバー採時が両者に一致する。単なる照会や引当の評価では残高の更新時刻を変更しない。HTTPで有効引当合計は `effectiveReserved` とし、Domain全属性と派生 `available` を返す。通常の画面整形はBFFで行い、在庫専用レスポンスDTOを増やさない。UC04の販売可能数は用途限定の `InventoryAvailability`、UC05〜07の調整履歴は `InventoryAdjustment` の全属性を返す。

UC01〜04の在庫評価もDomainで実施する（#52 PO合意）。通常の `InventoryRepository.findById(SkuId)` / `findByIds(List<SkuId>)` はSKU残高の保存属性を未評価Entityとして復元し、有効引当数・評価時刻は未確定（永続列なし）。ApplicationServiceは対象SKU群の予約を一括取得し、残高と予約は同一読取スナップショット、サーバーClockの評価時刻は1回・全SKU共通とする。Domainの `Inventory.evaluate(reservations, now)` は各予約の `evaluate(now)` / `holdsStock()` を使い、対象SKUの明細数量を正確に集計して新しい評価済みEntityを返す。重複予約、欠損・矛盾した在庫数、上限超過を成功として扱わない。未評価では有効引当数・販売可能数・調整を使用できない。登録時だけ初期在庫のゼロ引当を同時確定する。評価は元Entity・残高更新時刻・版を変更せず、調整時はSKUロック後の最新評価を使い、評価時刻と残高更新時刻の既存区別を維持する。既存の公開ApplicationService署名・HTTP属性は変更しない。

UC08/09/10/13/14の `InventoryReservation` は同じEntityで保存状態と評価済み状態を扱う（#395 PO合意）。RepositoryはIDで保存済みEntityをそのまま復元し、`evaluatedAt` は未評価（null、永続列なし）。ApplicationServiceは信頼できるサーバーClockのマイクロ秒精度の時刻を1回取得し、`reservation.evaluate(now)` で評価済みEntityを生成する。期限に達したHELDは新しいEntityのstateをEXPIREDとし、元Entity・版・明細は変更しない。評価時刻は初回確保時刻より前または直前の評価より前にはできず、EXPIREDは再評価してもHELDに戻らない。応答は必ず評価済みEntityを返すため、既存の公開ApplicationService署名とHTTPのstate/evaluatedAtの契約は変更しない。未評価Entityでの有効状態判定・延長・正式引当・出荷は禁止する。

GETでは評価済みEntityを保存しない。更新は既存のSKUロック→予約再読取後に同一のサーバー時刻で評価し、延長・正式引当などの成功した業務遷移だけを保存する。読取で導出したEXPIREDはそれだけでDB状態や版を変更する指示ではない。後続の失効確定・解除の永続化は承認済み状態遷移と未決事項の解決に従い、保存版・保存状態の照合を省略しない。

UC03の登録入力は外部の商品所属確認用 `productId` と `skuId` のみ、UC07の調整入力は `skuId/delta/kind/reasonCode` のみ。残高・版・時刻・監査主体はサーバーで確定するため、これらの入力は完成済みDomain Entityとは異なる。UCシグネチャ、認可、数量演算、物理ERDを変更しない。

## 2. 状態・同時実行

実在庫 onHand >=0、effectiveReserved = 現時点における有効な HELD（expiresAt>now）＋COMMITTED の明細数量集計、available=onHand−effectiveReserved >=0。実在庫だけをSKU行に保持、引当済数と販売可能数は予約から導出し二重正本にしない。GETは一貫したスナップショット・1つの現在時刻で評価、期限経過HeldはEXPIREDと表示する（読取で状態変更・履歴追記しない）。予約への次の書込でEXPIREDを確定し、失効履歴を追記可。期限を過ぎた予約を再利用せず、期限切れ処理の遅延でも在庫販売を妨げない。常駐在庫ジョブなし。集計負荷が顕在化した場合のみ永続カウンタの導入を再設計する。

```mermaid
stateDiagram-v2
  [*] --> HELD
  HELD --> HELD: 延長
  HELD --> EXPIRED: 期限到来
  HELD --> COMMITTED: 正式引当
  HELD --> RELEASED: 未成立補償
  COMMITTED --> RELEASED: 永続的未成立補償/注文取消
  COMMITTED --> SHIPPED: 一括出荷
  SHIPPED --> [*]
  EXPIRED --> [*]
  RELEASED --> [*]
```

- 在庫の全変更はSKU行をSKU ID昇順ロック、次に該当予約/出荷行をロック。同じ順序で複数SKUを扱う。予約明細は生成後不変、変更対象SKU集合の読取り後、SKUロック→予約再読取で状態と期限を再評価。単一SKU調整も同じロック。外部呼出し/待機中にDBロック保持しない。新規SKU登録はPK一意。
- 初回引当の作成時刻は全SKUロック確保後の信頼できるサーバー時刻（Clock、ノード時刻同期）。同一TXで全行の有効引当集計/不足確認→予約・全明細・操作結果。1SKUでも不足なら全体失敗。重複SKU行を拒否、1〜100SKU、正整数数量、MAX境界・算術overflowのチェック。初期15分。checkoutId一意、同じCheckoutに別キーで予約を積めない。失効後は新しいCheckout。
- 延長は一つの決済開始試行につき一度の永続リソース。引当HELDかつnow<expiresAt、サーバー判定で existing expiry >= now+5分なら変更不要、そうでなければ min(initialCreatedAt+20分, max(existingExpiry, now+5分))。上限のため5分を確保できない場合は409とし延長/PSP開始なし。Idempotency-KeyとattemptId一意、再送では初回結果を返し延長時刻を再計算しない。Extension結果は延長なしも記録する。ECは返却expiresAt/serverNowと購入受付状態を確認。
- 正式引当は有効HeldからCOMMITTED。注文IDはECが成立前に確保した固定候補、注文レコードは正式引当成功後のEC TXで成立。正式引当は期限なし。ECの期限/取消が先行し注文未成立なら、ECの永続補償決定の後にrelease（理由PRE_ORDER_COMPENSATION）。注文成立後は注文取消を確定したECからだけrelease（ORDER_CANCELLED とorderId必須）。同じ予約のorderId/checkoutIdは書換不可。未成立補償と注文成立の排他はEC #16。出荷・解除の競合は予約ロック・正しい状態で一方だけ確定。解放済／期限切れの同一解除は変化なし。SHIPPEDからの解除・EXPIREDからCOMMITTEDは禁止。
- 出荷は既存COMMITTED予約を全量消費。shipmentId/orderId固定、一予約一shipment。一括でonHandを明細数量だけ減らし、同TXで予約SHIPPED・出荷明細履歴・冪等記録。effectiveReservedが同量減る。外部APIが結果不明なら同キー再送またはGET、成功を偽装しない。ECは出荷業務確定前にこれを含む全操作の成功を確認。
- 手動調整は入荷(正delta)または棚差訂正(非0の正負delta)。onHand+deltaがeffectiveReserved未満なら409、負在庫不可。監査者・理由・差分・結果を追記。返品は別経路のみ。
- 返品入庫はECの現物受領・検品確定した再販可数量のみ。元出荷IDとSKU、returnId、累積戻し<=元出荷数量、1返却ID1取引、同一SKU重複拒否。在庫は返品申請・金融返金を自ら実行しない。元出荷明細を参照し、SKU/元出荷行ロック・同TXで実在庫を加算、返品履歴追記。非再販品は0数量操作で送らず、返金結果が不明でもECは金融/再入庫を独立追跡。出荷数量を超える入庫・他出荷への付替え不可。再販品のみ加算であるため全返品数量/金融上限の正本はEC。
- 操作の永続キーは用途・client・Idempotency-Key・正規化入力digestの組。別入力で同キー409、DB commit後応答喪失は元結果/関連リソースLocation返却、認可/所有を再確認。失敗結果を保存して同キーで成功しない場合、ECは元操作の確定結果確認後に新キーを使う。状態遷移・数量・操作結果・履歴は一つのTX。API/DB内部の障害は503等で業務拒否と区別。

## 3. 物理ERD候補

物理表名は複数形snake_case。SKU単位で実在庫だけを保持する残高表を `inventory_balances` とし、Domain集約名 `Inventory`、HTTPリソース `/inventories` は既存のままとする。その他もDomainの単数形クラス名・HTTPのフィールド名とは独立した物理名とする。

```mermaid
erDiagram
  inventory_balances ||--o{ inventory_adjustments : records
  inventory_balances ||--o{ inventory_reservation_lines : reserves
  inventory_reservations ||--|{ inventory_reservation_lines : contains
  inventory_reservations ||--o{ inventory_reservation_extensions : extends
  inventory_reservations ||--o| inventory_shipments : ships
  inventory_shipments ||--|{ inventory_shipment_lines : records
  inventory_shipments ||--o{ inventory_returns : original
  inventory_returns ||--|{ inventory_return_lines : contains
  inventory_shipment_lines ||--o{ inventory_return_lines : source
  inventory_balances {
    uuid sku_id PK
    bigint on_hand
    bigint version
    timestamptz updated_at
  }
  inventory_adjustments {
    uuid id PK
    uuid sku_id FK
    bigint delta
    bigint resulting_on_hand
    varchar(16) kind
    varchar(128) reason_code
    varchar(128) actor_ref
    timestamptz occurred_at
  }
  inventory_reservations {
    uuid id PK
    uuid checkout_id UK
    uuid order_id UK
    varchar(16) state
    timestamptz created_at
    timestamptz expires_at
    bigint version
    varchar(32) release_reason
  }
  inventory_reservation_lines {
    uuid reservation_id FK
    uuid sku_id FK
    bigint quantity
  }
  inventory_reservation_extensions {
    uuid id PK
    uuid reservation_id FK
    uuid attempt_id
    timestamptz effective_expires_at
    timestamptz evaluated_at
    boolean extended
  }
  inventory_shipments {
    uuid shipment_id PK
    uuid reservation_id UK
    uuid order_id UK
    timestamptz shipped_at
  }
  inventory_shipment_lines {
    uuid shipment_id FK
    uuid sku_id FK
    bigint quantity
  }
  inventory_returns {
    uuid return_id PK
    uuid original_shipment_id FK
    timestamptz received_at
  }
  inventory_return_lines {
    uuid return_id FK
    uuid shipment_id FK
    uuid sku_id FK
    bigint quantity
  }
  inventory_operations {
    varchar(128) client_scope PK
    varchar(64) operation PK
    varchar(64) key_hash PK
    varchar(64) input_hash
    varchar(128) result_ref
    varchar(32) result_status
    timestamptz completed_at
  }
```

- inventory_balances.sku_idは商品基盤外部ID、同一DB横断FKなし。on_hand>=0、version>=0。調整は追記、delta≠0、kind/actor/reason必須。INDEX(sku_id,occurred_at,id)。状態操作に伴う数量変更は出荷/返品履歴から再構成・監査可能。
- 予約order_idは正式引当前NULL、非NULL部分UNIQUE・確定後不変。expires_at>=created_at, expires_at<=created_at+20分。COMMITTED/SHIPPEDは上下の有効期限評価対象外。状態更新のversion増加、release_reasonは解放時必須。INDEX(state,expires_at)、明細PK(reservation_id,sku_id), INDEX(sku_id,reservation_id)。期限判定と残高集計・変更を同一ロック下で実施。
- 延長UNIQUE(reservation_id,attempt_id)、初回結果不変。出荷reservation_id/order_id各一意、注文ID照合。出荷明細PK(shipment_id,sku_id)・数量正・予約明細と一致。返品return_id一意、明細PK(return_id,sku_id)・FK(shipment_id,sku_id)→元出荷、shipment_idが親元出荷と一致する複合FK/制約。元出荷数量以内を元出荷行＋SKUロックで累積検証。INDEX(shipment_id,sku_id)。履歴不変、個人情報なし。
- 各列は原則NOT NULL。例外は予約の `order_id`（正式引当前）と `release_reason`（解除時以外）、操作記録の `result_ref`（関連リソースのない確定失敗の場合）。PK・FK・UNIQUEは図と上記制約に従う。予約明細・出荷明細・返品明細の1〜100件、SKUの重複禁止は明細PKと集約検証・同一TXで担保し、行単体CHECKだけでは保証しない。

### 3.1 API・Domain・DBの型と制約（#131/#143）

OpenAPIの型と制約を明記する。#250で見直したUC01〜03の在庫レスポンスを除き、既存のJSON/HTTP契約・業務制約を変更しない。APIの `id`、`delta`、`kind`、`lines`、`attemptId` 等はControllerで上記Java引数に対応させる。

| 対象 | API・Domain | 物理型・制約 |
|---|---|---|
| SKU、商品、調整、予約、Checkout、注文、決済試行、延長、出荷、返品ID | OpenAPI UUID、対応する型付きID（内部UUIDはNotNull、任意の注文IDは明示的に任意） | 保存対象はUUID、PK/FK/一意/NULLは上記。商品IDは登録時の照合入力のみ、外部IDにサービス間FKを付けない |
| onHand、resultingOnHand、effectiveReserved、available、version、quantity、delta | Java long/Long。JSON安全整数上限 M=9,007,199,254,740,991、残高/派生数/版0〜M、数量1〜M、delta −M〜M・非0（入荷は正）。制約例 @PositiveOrZero/@Positive、@Min/@Max、相関はDomain | BIGINT。保存対象は対応範囲CHECK、delta非0・入荷正CHECK、加減算・集計時にも上限/overflow検証。effectiveReserved/availableは派生値で列追加なし |
| reasonCode、actorRef | 1〜128 Unicodeコードポイント（OpenAPI minLength/maxLength）。reasonCodeは既存の運用理由コード、actorRefは検証済み主体から作成しクライアント入力にしない | `inventory_adjustments.reason_code` / `actor_ref` VARCHAR(128)、CHECK(char_length(...) >= 1) |
| kind、state、releaseReason | Enum、許可値はOpenAPI通り。kind=RECEIPT/CORRECTION、state=HELD/COMMITTED/RELEASED/SHIPPED/EXPIRED、releaseReason=PRE_ORDER_COMPENSATION/ORDER_CANCELLED（解除時のみ必須） | VARCHAR(16)/VARCHAR(16)/VARCHAR(32)、許可値CHECK。将来値を無制限に受け入れない |
| Idempotency-Key | HTTP必須、16〜128文字（既存OpenAPI）、DomainのIdempotencyKeyで再検証。元の値を短縮・正規化して別キーへ変換しない | 生キーの列なし。key_hash/input_hashはSHA-256の小文字16進64文字、VARCHAR(64)＋完全一致形式CHECK |
| client_scope、operation、result_ref、result_status | 内部の用途分離キー、操作名、結果参照、結果分類。各上限128/64/128/32を設計どおり維持し、非NULLなら非空。操作/結果分類の値集合と結果参照の構成は実装Issueで固定し、元の入力・資格情報・PIIを保存しない | `inventory_operations` VARCHAR(128/64/128/32)、長さ/確定した許可値CHECK。内部値の導出が上限を超える場合は切捨てず失敗し、識別子設計を見直す |
| 時刻、extended | 時刻はInstant（API date-time）、サーバーClock、同一評価時刻（任意の調整履歴検索範囲は省略可能）。extendedはboolean | TIMESTAMPTZ、BOOLEAN。サーバー生成・保存する時刻はPostgreSQLのマイクロ秒精度で確定し、期限境界は同じ精度で判定して復元後に結果が変わらないことを検証 |
| 明細と操作結果 | 明細1〜100件・同一SKU重複なし、関連リソースから取得。操作結果の永続参照方式は変更しない | 正規化明細表、操作参照・分類のみ。JSON/JSONBやTEXT列は追加しない |

JSON Schema/OpenAPIの文字列長とPostgreSQL UTF-8 VARCHAR(n)の文字数はコードポイント単位。Java String.length()/標準 @Size（CharSequence）はUTF-16コードユニット単位なので、日本語BMPや補助文字（例：😀）で差が出る。対象文字列は@NotNullとコードポイント数によるBean Validation制約（独自Constraintまたは同等の明示検証）を共通化し、コードポイントを数え、非空・上限を検証する。結合文字は別コードポイント、書記素クラスタやバイト数では数えない。OpenAPIが禁止していない空白だけの値を@NotBlankやtrimで新たに拒否しない。DB非対応のNULや不正サロゲートは切捨て・代替変換せず安全な入力違反として扱う。HTTPヘッダーは使用するHTTP実装で有効な値に限定し、Idempotency-Keyの解釈とハッシュ化は往復・再送試験で確認する。

DomainのEntity/Value ObjectはJakarta Bean Validationでローカル制約（@NotNull、@Valid、@Sizeは収集要素数、数値制約、Patternはハッシュなど）を付与し、Spring非依存の共通DomainValidatorでValidatorFactory/Validatorを再利用する。constructor/Factory/DB復元のすべてで初期化後に明示実行。recordのcompact constructorでは代入前のthisを検証せず、必要なら明示canonical constructorで初期化後に検証する。明細は防御的コピー＋@Validで子要素も検証し、変更後も不変条件を保つ。違反は安全なConstraintViolationException等として拒否、値や主体・入力キーをエラー/ログに露出しない。Controllerの形式検証だけに依存しない。

状態別注文ID/解除理由、期限/状態遷移、明細重複、全SKU確保、残高・有効引当の一致、出荷元との一致・累積返品上限はBean Validationだけで置換せず、Domainと既存TX・ロックで維持する。現時刻との相関は復元時に機械的にHELDを拒否せず、従来の有効状態評価に従う。Javaのnullable DB値は復元時に検証して、null→0や空文字へ変換しない。
- 操作記録は上記PK、入力digestと確定時刻、結果参照を保存、生Bearer/PIIを保存しない。API応答喪失時も同じ業務IDで結果を照会できる。操作ログの保持は取引復旧期間と合わせて運用設計。

## 4. APIと異常系

[API別定義一覧](api/inventory/README.md) を正本候補とする。Private Spring、用途のscope、staffは在庫閲覧/調整別、調整・登録はMFA。EC M2Mは販売可能数と自身のCheckout/Order/Shipment/Return用途、調整・全在庫履歴は不可。商品/SKU在庫未登録は販売可否を0として扱い、存在しない在庫を自動生成しない。検索Pageは0始まり、size最大100。Idempotency-Keyは状態変更必須、同じ内容だけ元操作の確定結果と同じLocationを再送。状態が進んだ可変リソースの現在状態はGETで確認する。201/Location、GET/PATCH 200、構文400/認証401/認可403/不明404/不足・競合409/不正数量422/依存障害503。予約の不足時は不足SKUと要求数/availableのみ返し、カートへ戻す。

| UC | HTTP | リソース |
|---|---|---|
| 01/03 | GET/POST | /inventories |
| 02 | GET | /inventories/{skuId} |
| 04 | GET | /inventory-availabilities?skuId=… |
| 05/07 | GET/POST | /inventory-adjustments |
| 06 | GET | /inventory-adjustments/{adjustmentId} |
| 08/09 | POST/GET | /inventory-reservations |
| 10/13/14 | GET/PATCH | /inventory-reservations/{reservationId} |
| 11 | POST | /inventory-reservation-extensions |
| 12 | GET | /inventory-reservation-extensions/{extensionId} |
| 15 | POST | /inventory-shipments |
| 16 | GET | /inventory-shipments/{shipmentId} |
| 17 | POST | /inventory-returns |
| 18 | GET | /inventory-returns/{returnId} |

/inventory-reservations/{reservationId} PATCHはJSON Merge PatchでCOMMITTED＋orderId または RELEASED＋reason（必要に応じorderId）の片方だけ受け入れる。HTTP mappingは1つ、内容からサービスメソッドを選択する。共通transition権限に加えCOMMITTEDならec.inventory.commit、RELEASEDならec.inventory.releaseを検証する。外部から予約明細/期限/確定済みorderIdを任意上書きさせない。期限延長は監査可能な別業務リソース（Extension）で、APIクライアントが任意のexpiresAtを指定しない。出荷/返品は個別の取引リソース。GETは副作用なし。

### 4.1 在庫認証境界の具体化案（#410・POレビュー前）

承認済み [#284/#285 共通認証契約](ARCHITECTURE.md#m2m-共通認証契約284) を適用する。全在庫 API の既存 audience `inventory-api` と [個別 API の操作権限](api/inventory/README.md) は変更しない。同一 audience でも認証主体・発行元・client・権限 claim を分離し、以下の組を独立に確認する。

- スタッフ：staff Realm の EC 管理 BFF 専用 confidential client `admin`（既存共通契約）を使用し、`member-admin` を流用しない。Authorization Code + PKCE、既存 staff と同じ必須 MFA、署名済み `azp` の `admin`、単一 audience `inventory-api`、`resource_access.inventory-api.roles` の対象操作 role を完全一致で照合する案。staff 側も信頼済み環境設定で staff Realm の issuer、RS256、JWKS を固定し、未検証 issuer から URL を選択しない。署名、access token 種別、期限（exp、nbf が存在する場合は nbf）、非空の正しい subject と必要 claim の型・値を検証する。既存の在庫閲覧/調整権限は別であり、調整から閲覧への暗黙昇格は行わない。機微操作では既存方針どおり現在の権限・MFA 確認を Security Filter 内で完了し、確認不能なら拒否して ApplicationService/業務 TX に進めない。UC03/07 は登録・調整の既存 MFA 条件を維持する。MFA の強度、再確認条件、現行性確認の具体的な実装方法は既存スタッフ認証契約に従い、本差分で増減させない。商品・在庫・EC の各対象 API 専用 token の取得・保管は #63 で確定する。
- EC backend：機械専用 `m2m` Realm、在庫との接続用途専用 confidential client `ec-inventory`（新規 client 名の提案）、Client Credentials のみ、単一 audience `inventory-api` と署名済み `azp`/`sub` の登録組を照合する。署名済み `scope` claim を空白区切りの完全一致で扱い、初期 UC04 の許可 scope は `ec.inventory.read` のみ。UC08–18 は対応する業務実装の有効化時に、下表の既存 scope のみを段階付与する。許可集合外の scope や role による代用、接頭辞/wildcard、他 client/subject/issuer、ユーザー token、ID token、Auth.js JWT は拒否する。共通契約の issuer/RS256/JWKS 固定、最大5分の短命 JWT（受理上限を clock skew で延長しない）、通常の毎要求 introspection 不要、緊急時に対象 allowlist を全稼働インスタンスで失効させる方針を維持する。
- 同一 audience でも固定 issuer ごとに専用 decoder/validator と権限 namespace を分離し、設定がない場合や確認不能の場合はその経路を拒否する。実 Keycloak でスタッフの MFA と既存機微操作の現行性確認が成立すると実証できるまで staff 経路を有効化しない。権限の namespace は staff の対象 API client role と M2M の `scope` を混用しない。有効な認証済み主体だけを SecurityContext に設定し、ApplicationService の Method Security で対象操作・用途と業務上の対象/状態を確認する。EC は自身の永続 Checkout/Order/Shipment/Return 参照のみを扱い、在庫管理や全調整履歴にはアクセスできない。スタッフに EC 引当/出荷/返品操作の権限を与えない。この境界で原価・価格・顧客データは公開しない。

| 主体 | UC | 既存の必要権限（変更なし） |
|---|---|---|
| staff | 01/02/05/06 | `inventory.read` |
| staff | 03/07 | `inventory.adjust`（登録・調整の MFA 条件を維持） |
| EC M2M | 04 | `ec.inventory.read` |
| EC M2M | 08 | `ec.inventory.reserve` |
| EC M2M | 09/10/12 | `ec.inventory.reservation.read` |
| EC M2M | 11 | `ec.inventory.extend` |
| EC M2M | 13 | `ec.inventory.transition` ＋ `ec.inventory.commit` |
| EC M2M | 14 | `ec.inventory.transition` ＋ `ec.inventory.release` |
| EC M2M | 15 | `ec.inventory.ship` |
| EC M2M | 16 | `ec.inventory.ship.read` |
| EC M2M | 17 | `ec.inventory.return` |
| EC M2M | 18 | `ec.inventory.return.read` |

UC03 の在庫→商品 SKU 存在/所属確認は既存 `inventory.product.read` の別 M2M 接続用途であり、今回の受信 client を流用しない。その client 名・環境設定は UC03 の実装前に別途確定する。実 issuer URL、service-account sub、secret は環境設定・秘密管理の対象で、本設計に実値を記載しない。

認証境界の実装は #410 の設計レビュー後、専用 decoder/validator と標準 Resource Server/Method Security を用い、業務 API を公開せず health のみ匿名、未設定・検証不能・他経路 fail closed とする。実 Keycloak で staff/EC 正常 token と issuer/client/audience/subject/scope/role/種別/期限（最大5分境界）/鍵更新/MFA/機微操作の現行性/緊急失効の負例を検証し、認可拒否時に業務 DB に到達しないことを確認する。401/403 は [共通 Problem Details](api/PROBLEM_DETAILS.md) に従う。必要な POM 変更・Harness 指紋は別途限定承認を取得する。#52 の UC01/02/04 等の業務実装はこの認証境界が通ってから行う。既存の全17 API、HTTP/JSON、ERD、UC、Domain、数量・状態遷移・権限は変更しない。

### 4.2 #410 初期実装スライス（EC M2M のみ・POレビュー前）

§4.1 と #284/#285 の共通認証契約をそのまま具体化する。
初期対象は #52 の UC04（[販売可能数検索](api/inventory/search-inventory-availabilities.md)）だけ。
本差分では HTTP/JSON、Domain、ERD、権限・業務処理・実設定を変更しない。

| 項目 | 初期契約 |
|---|---|
| 呼出用途 | EC backend → 在庫。EC BFF、顧客、staff、他の機械用途は不可 |
| 発行元・鍵 | 信頼済み環境設定の `m2m` Realm issuer と JWKS を固定、RS256 署名検証 |
| client / grant | `ec-inventory` confidential client（§4.1の提案）、Client Credentials のみ。他 grant・token exchange は無効 |
| audience | `inventory-api` 単一。追加/混合 audience は拒否 |
| 主体 | 署名済み `azp=ec-inventory` と実 service-account `sub` の登録組。issuer と併せた固定 allowlist で用途を束縛 |
| 操作 | UC04 の `ec.inventory.read` のみを初期許可。署名済み scope を空白区切りの完全一致で検証 |
| 有効性 | access token 種別、iss、exp、nbf（存在時）、必須 claim の型、iat と exp の時系列・寿命最大300秒。許容 skew で受理上限を延長しない |
| 設定 | 実 issuer URL/sub/secret を文書・コード・ログに記録しない。環境設定・秘密管理に委ねる |

- 初期 scope 以外は付与・受理しない。role、prefix、wildcard による代替は禁止。
- §4.1 の UC08/09/10/11/12/13/14/15/16/17/18 の既存 scope は、各業務実装の別スライスで有効化。UC13/14 の二重 scope 必須条件も維持する。
- 原価・価格・顧客データ、在庫管理、調整履歴、他用途の操作を公開しない。
- 通常は毎要求の introspection なし。client 停止・権限剥奪後の既発行 token は最大 TTL まで。
- 緊急時は受信側 allowlist の登録組を全稼働インスタンスで失効させ、既発行 token も拒否したことを確認する。
- 専用 decoder/validator を使用。未設定・検証不能・汎用 decoder fallback は拒否し、未検証 token から issuer/JWKS URL を選ばない。
- 有効な認証済み機械主体のみ SecurityContext に設定し、UC04 の公開 ApplicationService で Method Security を適用する。業務 DB アクセスより前に拒否する。
- 認証不能は401、認証済みでも操作不許可は403。共通 Problem Details を使用し、生 token/秘密をログ・エラーに出さない。
- 認可基盤単独では既存 health のみ匿名、業務 HTTP は閉じたまま。UC04 の公開は別の業務実装・レビューで行う。

#### 初期受入（未実施）

- 隔離した実 Keycloak で Client Credentials の正例、発行 token の署名・種別・claim 型・単一 audience・scope mapper・300秒境界を確認。
- 別 issuer、顧客/staff、他 client、異なる sub、混合/欠落 audience、別 grant/ID token、署名不正を拒否。
- 欠落・不正型 claim、期限切れ、未来 nbf/iat、寿命超過、scope 欠落/余分/role のみ/部分一致/ワイルドカードを拒否。
- 実鍵の rotation、通常停止後 TTL 経過、緊急 allowlist 失効（同一の有効 token も拒否）、設定欠落・鍵取得不能の fail closed を検証。
- 全 staff 操作・後続 EC 操作の拒否、認可失敗時に DB へ未到達・秘密非露出であることを確認。実環境の資格情報、設定、DB は利用しない。
- 独立/公式レビュー、Java/Harness・最新CI、必要 POM 指紋の限定承認、重要セキュリティ実装の PO レビューを経る。

#### 段階分離と PO 確認

- staff UC01/02/05/06 の `inventory.read` と UC03/07 の `inventory.adjust`（登録・調整 MFA）は変更しない。
- staff currentness/MFA の具体方式は #264 の別レビューに従い、実証・承認まで staff 経路すべてを拒否する。
- UC03 の在庫→商品 `inventory.product.read` は別用途。#63 の BFF 認証とともに本スライス対象外。
- PO確認は §4.1 の提案 client 名 `ec-inventory` の確定、および UC04 の M2M 検証を staff と独立に通過条件とする段階分離のみ。
- 承認後も UC01/02 その他の staff 業務は既存の staff 認証境界の合意・実証を待つ。現段階では §4.1 の業務公開ゲートを変更しない。

## 5. 受入・依存

#143設計差分はPOレビュー後に採用。現在未実装の在庫Domain/DBは #52/#56/#96 の各実装でこの制約を引き継ぐ。実装時点で既適用migrationが存在する場合は書換えず、実データ検証・切捨てなしの追加migration、SQL/Mapper/テストを同時更新する。Unicode境界（0/1/128/129コードポイント、補助文字、結合文字）、生キー15/16/128/129文字、数値0/1/M/M+1・符号反転/加算overflow、null・不正UUID/enum/hash、直接構築・復元・状態遷移、実PGでの長さ/CHECK/PK/FK/一意制約を検証する。既存並行引当・延長/解放・出荷競合・過剰返品試験を維持し、Provider依存・Harness適合・独立/公式レビュー・CIを確認する。設計時点で実装・DB試験を済ませた扱いにはしない。

#52：SKU登録・調整・照会、未知SKU/認可、負数・引当以下の調整、同時操作、audit/結果照会。#56：最後1点に対して同時引当、全SKU失敗rollback、期限境界/最大20分/再送、延長対失効、正式引当対解除、出荷対取消、Checkoutの応答喪失。#96：再販可数量だけ戻す、再送・並行過剰入庫拒否、違う元出荷/SKU拒否、金融完了と入庫進行状態の独立。各自実PG/Compose、M2MとStaffの認証認可、既存Harness/CI。#118の正式承認と#18成立前には業務実装を開始しない。
