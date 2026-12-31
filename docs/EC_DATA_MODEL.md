# ECバック 物理データモデルと重要トランザクション（#117候補）

正本IDの物理型 `uuid`、小文字ハイフン付き36字のAPI/イベント表記、新規単独PKの原則UUIDv7（既存参照はそのまま）は[共通識別子契約 #155](ORDER_EVENT_ID_CONTRACT.md)を参照。業務キー・外部ID・相関ID等は既存契約を維持し、UUIDの大小はsequenceの代用にしない。

[UC/API](EC_API_ERD_USECASES.md) ／ [カラム名・物理型・PK/FK/UKを含む詳細ERD（6図）](EC_PHYSICAL_ERD.md)。以下は論理名から物理表へ具体化した候補（物理表名は複数形snake_case、Domainクラスは単数形）。各serviceの認証主体・DB・ロールを分離。外部SKU/Member/PSP/inventory/point IDsはDB横断FKを張らない。注文基盤の正本はEC。通貨JPY整数円、数量正整数、時刻UTC/JST業務日を区別。金額/数量計算のoverflowを拒否。版・作成更新時刻・操作者など必要な監査は記録、ログに秘密・個人情報は出さない。

## 共通の文字列型・Domain制約（#131）

上限付きの文字列は以下の `VARCHAR(n)` を物理型とし、OpenAPIの上限・Domain制約を合わせる。enumは列長だけでなく許可値CHECK、外部UUIDはuuid型、SHA-256 digestはVARCHAR(64)＋小文字16進チェック。自由記述でもAPI上限があるものはVARCHARとする。JSONB等のスナップショットに含む文字列も同一業務上限を検証する（配送先は列およびsnapshot共通）。必要なサーバー生成キー・コードも上限を設ける。

| 対象 | 文字列列の型 |
|---|---|
| 商品・分類 | ec_products.title VARCHAR(150), description VARCHAR(5000)；ec_categories.code VARCHAR(50), name VARCHAR(100)；価格price_type VARCHAR(16) |
| 商品画像・証憑 | catalog_images.object_key / transaction_documents.storage_key VARCHAR(256)（自社が生成するASCIIキー）、mime_type VARCHAR(32)、sha256 VARCHAR(64)、document_number VARCHAR(64)、kind VARCHAR(32) |
| 配送先・注文配送snapshot | recipient_name VARCHAR(100), postal_code VARCHAR(10), prefecture VARCHAR(20), city VARCHAR(100), address_line1 VARCHAR(150), address_line2 VARCHAR(100) NULL, phone VARCHAR(32) |
| 支払手段 | display_brand VARCHAR(24)（許可済mock fixtureのみ）、display_last_four VARCHAR(4)＋4桁数字CHECK。生token/CVC/PANは持たない |
| 注文/出荷明細 | order_number VARCHAR(64), sku_name/category_name VARCHAR(200)（#19 event上限）、price_type VARCHAR(16), line_type VARCHAR(16) |
| 返品・代理受付・保全 | order_returns.reason VARCHAR(1000), verified_case_id/verified_case_reference VARCHAR(200)（外部の不透明なケース参照）、requester_kind VARCHAR(32), decision_reason/inspection_reason/reason_code VARCHAR(200)、操作者/actor_ref VARCHAR(200) |
| 状態 | 各state/status/種別コード VARCHAR(32)（許可値は該当表・API契約） |
| 操作・復旧 | client_scope VARCHAR(128), operation VARCHAR(64), kind/last_error_code/reason_code VARCHAR(200), operation_key/external_idempotency_key/request_key VARCHAR(128), idem_key_hash/input_digest/capability_hash VARCHAR(64), capability_key_version VARCHAR(32), result_ref / verified_case_reference VARCHAR(200) |
| Outbox | business_key VARCHAR(200), event_type VARCHAR(32), 文字列として保持する業務ルール版 VARCHAR(200)（#19 event契約）。payloadは契約で定めるJSON、相関ID VARCHAR(200) |

Domain Entity/Value Objectのローカル制約はJakarta Bean Validationと、フィールド初期化後に明示実行するDomainValidatorで保証する。DomainにSpring依存を持ち込まない。生成・復元・状態遷移後の不変条件、文字数境界（Unicode含む）、相関・金額・数量・状態の集約制約を単体/実DBで検証する。詳細化時にUUID/数値/日時を文字列へ無意味に変換しない。

## 1. 商品掲載・価格・カート

```mermaid
erDiagram
  products ||--o| ec_products : source
  skus ||--o{ ec_skus : source
  ec_products ||--o{ ec_skus : contains
  ec_skus ||--o{ ec_prices : prices
  ec_products ||--o{ ec_category_links : links
  ec_categories ||--o{ ec_category_links : listed
  ec_categories o|--o{ ec_categories : parent
  ec_products ||--o{ ec_image_links : images
  catalog_images ||--o{ ec_image_links : referenced
  carts ||--o{ cart_items : contains
  carts ||--o| cart_claims : claimed
```

| 表 | PK/FK・主な列 | 一意制約・索引・NULL/状態 |
|---|---|---|
| products / skus / brands / product_categories / tax_classifications / tax_rates / replication_heartbeats | #116論理レプリケーション公開表と同名PK/版・時刻、SKU所属/税分類/公開標準価格・共通ポイント可否 | subscriber表はEC runtimeにSELECTのみ。論理レプリケーションの送受信で同一スキーマ・テーブル名を使用する（#131で商品基盤側ERDと整合）。原価/非公開表は複製しない。初期sync完了/遅延・heartbeat/tx整合を検証。障害・欠損・税率重複では販売停止。 |
| ec_products | id PK uuid, master_product_id UK, title, description, status, published_from/to NULL, representative_sku_id NULL, version | DRAFT/PUBLISHED/SUSPENDED/RETIRED。公開時は有効な代表SKUと価格あり。代表は所属するEC SKUのみ、廃止/除去時は変更または販売停止。コード・原価等を複製しない。status/published_from索引。 |
| ec_skus | (ec_product_id,sku_id) PK, product FK, master SKU外部ID, sell_enabled, point_earn_allowed, point_redeem_allowed, state, version | master SKUの所属検証、共通ポイント可否とEC可否ANDのみ。SKUのEC商品重複登録不可（sku_id UNIQUE）。廃止の物理削除なし。 |
| ec_prices | price_id PK, (ec_product_id,sku_id) FK, amount bigint, price_type, effective_from, effective_to NULL, version | 正/ゼロ円、INCLUSIVE/EXCLUSIVE、UTC半開区間[from,to)、不整合/重複禁止。将来版のみ修正、採用済み版は不変。親SKU行ロック＋DB制約。 |
| ec_categories | id PK, parent_id self FK NULL, code UK, name, display_order, state, version | 自己・循環禁止、参照中廃止不可、階層変更を直列化。ACTIVE/RETIRED。 |
| ec_category_links | (ec_product_id,category_id) composite PK/FK | 多対多、分類階層と共通商品カテゴリは別。 |
| catalog_images | id PK, object_key UK, mime_type, size_bytes, sha256, state, created_at | 許可MIME・実データ照合、サイズ制限、private storageのランダムkey。画像自体はversion固定。PENDING/READY/FAILED。 |
| ec_image_links | (ec_product_id,image_id,position) PK/FK, sku_id NULL | sku_idがあれば同商品所属; 商品/在庫画像は管理設定。positionの一意（親/skuごと）。READY画像のみ。閲覧用画像のURLは許可済み公開配信経路から生成、未公開素材を露出しない。 |
| carts | id uuid PK, owner_member_id NULL, capability_hash NULL, capability_key_version NULL, version, created_at, updated_at, state | 匿名は内部BFF資格＋ランダム能力証明（ハッシュのみ格納）、ログイン後はmemberId所有。状態ACTIVE/CLAIMED/EXPIRED。クライアントに生tokenをログ表示しない。BFFのHttpOnlyセキュアcookie保管、URLに能力証明を載せない。 |
| cart_items | (cart_id,sku_id) PK, carts FK, quantity, line_version | sku_idはマスタSKU参照、数量>0。carts版は全変更で更新。 |
| cart_claims | claim_id PK, cart_id UK FK, member_id, claimed_at | 同一匿名カートは同一本人へ一度だけ。旧能力証明は無効化。 |

商品公開/価格を返す際、顧客向けGETは商品/販売SKU・公開期間・マスタ公開廃止状態・同期状態・参考税込額・在庫応答を評価。顧客は未公開/停止/廃止の取得不可、スタッフの管理GETは別認可。公開時の参考税込は通常配送の税率を使うだけで、最終精算はCheckout。EC価格版を共通標準価格から初期入力する場合はコピーのみ、後のマスタ改定でEC販売価格を自動書換しない。価格版の新規登録で直前OPEN版の終了を設定する場合は親ロック下で同時に確定。複数カテゴリ掲載で基幹の共通分類を二重計上しない。

画像アップロードは管理BFFからmultipart（画像ファイル、最大5MiB候補、jpg/png/webp許可、SVGや任意URL不可）。ストレージ操作はDBロック外、登録ID/操作キーを先に永続化、同一key・hashと実体を確認しREADYへ。公開パスにはREADYかつ公開商品に使用中の画像だけを出す。画像の更新は新ID作成とリンク差替、古い取引画像を破壊しない。現地開発private local、本番private object storage+許可された配信方法、具体配信は#24。

カート入力時は販売可否・数量・商品表示を再評価するが在庫を確保しない。本人のCartに他人のIDを付け替えない。同一ブラウザで匿名からログインしたとき旧能力証明と本人資格を両方確認してロック下で所有者を固定、旧証明では読取/書込不可、同一claim再送のみ本人確認して結果返却。複数端末のカート統合は対象外。

### 匿名カートの認証後引継ぎ（UC26/27）

```mermaid
sequenceDiagram
    actor Browser as 顧客ブラウザ
    participant BFF as 顧客BFF
    participant Auth as Auth.js / Keycloak
    participant EC as ECバック
    participant DB as EC DB
    Browser->>BFF: カート追加（未ログイン）
    BFF->>EC: POST /carts（BFF用途認証）
    EC->>DB: cartId + 所有証明digest 保存（匿名）
    EC-->>BFF: cartId + 一時所有証明
    BFF-->>Browser: Secure・HttpOnly Cookie（cartIdと所有証明）
    Browser->>BFF: ログイン
    BFF->>Auth: OIDC認証
    Auth-->>BFF: 認証済み本人資格
    BFF->>EC: POST /cart-claims（本人token + Cart-Capability + cartId）
    EC->>DB: Cartロック・証明照合・owner_member_id設定・証明無効化・Claim記録
    DB-->>EC: 同一TX確定
    EC-->>BFF: claimId / cartId
    BFF-->>Browser: 匿名Cookie解除、本人カートを表示
```

Cart IDだけでは所有権を得られない。匿名証明を持つ認証済本人に一度だけ引き継ぎ、別memberへの横取りを拒否。応答消失時も同じ本人・cartId・操作キー・元証明を検証して既存Claim結果を返す。BFFは引継ぎ確認前にCookieを消去しない。未認証時の秘密はブラウザJSやURL、ログに露出させない。

## 2. EC配送先・支払手段管理

```mermaid
erDiagram
  member_trade_gates ||--o{ delivery_addresses : owns
  member_trade_gates ||--o| ec_payment_customers : maps
  ec_payment_customers ||--o{ ec_payment_methods : stores
```

| 表 | PK/FK・主な列 | 制約 |
|---|---|---|
| member_trade_gates | member_id PK（外部member UUID）, state, active_closure_id NULL, version | ACTIVE/PREPARED/CLOSED、会員基盤権威状態と並行受付のローカル排他。 |
| delivery_addresses | address_id PK, member_id, recipient_name, postal_code, prefecture, city, address_line1/2, phone, version, updated_at | member_idと対象所有、住所の任意追加/更新/削除。配送先はEC所有、会員住所は会員APIから取得して候補として提示。住所保持に必要なPIIのみ。退会後削除。 |
| ec_payment_customers | member_id PK, merchant_reference UK, psp_customer_id UK NULL, status, operation_key UK | PSP顧客生成の不明状態を永続化。merchant_referenceはランダム識別子でPIIなし。 |
| ec_payment_methods | id PK, member_id FK→ec_payment_customers, psp_method_id UK NULL, state, display_brand, display_last_four, operation_key UK | 複数保存手段可。mockのみ、実PAN/CVCなし。作成・無効化結果追跡、退会時保存利用停止/紐付け削除。元取引のcapture/返金参照は別保持。 |

住所/支払手段の本人所有と退会準備の排他は member_trade_gates。同一ロックで受付を固定→外部呼出しは短いTX外→結果を保存。退会prepareで保存操作進行中なら拒否/待ち、Closed後に旧IDで再保存不可。PSPの保存カードの表示情報はPSPの参照だけ、外部決済資格はEC固有Mapから解決。実カードを入力させない。カード未選択で非ゼロ請求は422。

## 3. Checkout・決済試行・注文・出荷

```mermaid
erDiagram
  member_trade_gates ||--o{ purchase_admissions : gates
  carts ||--o{ checkouts : starts
  checkouts ||--o{ checkout_lines : contains
  checkouts ||--o{ payment_attempts : retries
  checkouts ||--o| ec_orders : completes
  payment_attempts ||--o| ec_orders : accepts
  ec_orders ||--|{ order_lines : contains
  ec_orders ||--o| order_shipments : ships
  order_shipments ||--|{ shipment_lines : records
  ec_orders ||--o| order_delivery_pii_records : delivers
  ec_orders ||--o{ outbox_events : emits
```

| 表 | PK/FK・主な列 | 制約 |
|---|---|---|
| purchase_admissions | admission_id PK, member_id FK, checkout_id UK, order_id NULL UK, state, operation_key, version | ACTIVE/ORDER_ACTIVE/COMPENSATING/CLOSED。外部未確定がある間は受付終了不可。会員単位退会競合、既成立orderへ同TX引継ぎ。 |
| checkouts | id PK, cart_id FK, member_id, cart_version, state, inventory_reservation_id NULL UK, expires_at NULL, delivery_snapshot NULL（終端状態はNULL）, requested_points, quote_id, quote_version, gross/tax/net/discount/shipping/charge yen, created_at, version | REQUESTING/OPEN/PROCESSING/FINALIZING/COMPLETED/EXPIRED/CANCELLED。OPENは有効引当・価格スナップショット、外部不明状態は確認中。金額非負、quote成立時凍結。 |
| checkout_lines | (checkout_id,line_id) PK/FK, cart_id, sku_id, quantity, cart_line_version, product/price/tax/point_rule_version、単価税種別・見積税率、共通/ECポイント可否、価格/値引/税/付与見込配賦 | checkouts確定後は明細数量不変、全SKU一括引当。カート消込は元明細版・数量を照合。 |
| payment_attempts | id PK, checkout_id FK, order_candidate_id UK, state, quote_id/version, charge_yen, points, payment_method_id NULL, psp_authorization_id NULL, point_reservation_id NULL, point_reservation_decision, external_operation_keys, process_lease_id/until, version, created_at | Checkout内稼働中の試行は部分UNIQUE、支払成功前のOrderなし。元Checkout版/固定quote、冪等キー、PSP UNKNOWNでは別キー禁止。 |
| ec_orders | id PK（候補注文ID）, order_number UK, checkout_id UK FK, attempt_id UK FK, member_id, state, last_trade_completed_at NULL, agreed_gross/charge/discount/shipping yen, point_total, earned_rule_version, psp_authorization_id NULL, inventory_reservation_id, point_reservation_id NULL, accepted_at, version | 一注文一成立、固定金額、未完了注文へ受付引継ぎ、gross-discount+shipping=charge（各項の意味を税含/含まないで統一）、card=0ならPSPなし。配送状態/取引完了日を保持。INDEX(member_id,accepted_at,id)、status。 |
| order_lines | (order_id,line_id) PK/FK, source_checkout_line_id, sku_id, common_category_id/name snapshot, sku_name, quantity, price_yen, price_type, adopted_price_version, quote_tax_rate_snapshot, point_eligibility/version, gross_amount, used_points, allocated_discount, charge_amount | SKU/価格/数量/税の引用は不変、合計と注文一致、ポイント値引は利用可商品だけ。送料は別scope、point対象外。 |
| order_delivery_pii_records | order_id PK/FK, recipient_name, postal/address, phone, masked_at NULL | 目的限定、元注文の配送snapshot。個人情報列のみmask、注文金額/証憑不変。 |
| order_shipments | shipment_id PK, order_id UK FK, state, capture_id NULL UK, inventory_shipment_id NULL, operated_by, shipped_at NULL, operational_date NULL, gross/discount/charge/tax/net/earned_points, version | 一括出荷のみ。PENDING/CAPTURED/CONFIRMED/PAYMENT_ATTENTION等、CONFIRMEDは外部成功と税明細確定、元gross/charge固定。 |
| shipment_lines | (shipment_id,line_id) PK/FK, source_order_line_id (SHIPPING時NULL), line_type, SKU/分類snapshot, quantity, gross/discount/charge/tax/net, tax_rate_bps, used_points, earned_points, earn_rule_version | 正常明細と税率別端数・固定通番の元配賦、総額合計、後日変更不可。送料別line type。PRODUCTのみ同一注文の元明細を参照し、SHIPPINGは独立行（1出荷に最大1件）。#19イベント契約に合わせて確定値。 |

```mermaid
stateDiagram-v2
  [*] --> REQUESTING
  REQUESTING --> OPEN: 一時引当成功
  REQUESTING --> CANCELLED: 明確失敗・補償完了
  OPEN --> PROCESSING: 決済試行
  PROCESSING --> FINALIZING: 条件成功
  PROCESSING --> OPEN: 明確失敗＆補償済
  FINALIZING --> COMPLETED: 注文成立
  OPEN --> EXPIRED
  OPEN --> CANCELLED
  PROCESSING --> EXPIRED
  PROCESSING --> CANCELLED
  FINALIZING --> EXPIRED
  FINALIZING --> CANCELLED
```

- 会員資格は会員基盤の最新 GET /member-eligibilities/{memberId}、会員IDは検証済みtokenから解決。受付と退会prepareを同一 member_trade_gates 行ロック。本人資格確認→Gate→Cart/Checkout/Order→関連操作のロック順。外部呼出し前に購入受付とCheckout/candidate/ref/操作キーをコミット、ロック保持せず在庫同期POST。1SKU不足は全体失敗、結果不明はREQUESTING/受付継続。成功時のみOPEN、在庫から返る期限15分/最大20分を利用。期限切れ・カートに戻るの明示操作で未成立終了を確定し、同期解除＋不明操作を補償ジョブへ。ブラウザ閉じでは自動終了要求しない。
- Checkout作成は本人カートSKU選択（正規明細数量を使用）、価格/税レプリカ状態を検証。支払手段/配送先/使用ポイントは選択後quote version更新。会員登録住所をBFFが候補にし入力または保存EC住所を本人認可で選択。アドレスsnapshotを取得後の住所変更は波及しない。配送先/ポイント/見積の変更はOPENのみ、数量変更は解放し新Checkout。価格差は購入者再確認を要し、勝手な増額/減額をしない。購入の前提は会員資格と有効引当。仮会員購入・獲得可、本会員利用可、ポイントは税・送料契約の通り。
- 注文精算：#15/#16/#17に従う。値引は商品税込額範囲、送料は固定/閾値、利用不可SKU除外、値引配賦、税率別合算・一回切捨て/安定配賦、付与は採用版で値引後税抜対象額100円1pt等。顧客請求額固定、税率改定を跨いでも出荷時に適用税内訳を確定するが合計を変更しない。フィールドの総額照合とoverflowチェック。部分返品は元固定配賦を使用。税計算の仕様とUTは#60。
- payは本人/版/引当/quote/配送先/支払方法固定、Checkoutを短TXでPROCESSING, Attemptを生成（候補orderIdを確保）。必要なら期限延長（在庫APIのResult/期限）→ポイント予約（Checkout/Attempt ID）→模擬確認token発行/PSP与信（0円は省略）→正式在庫引当（候補orderId）→ECローカルTXでGate/Checkout/Attempt版とlease/受付/期限を再検証。Order+全明細+配送snapshot+Outbox(OrderAccepted)+Checkout COMPLETED+Attempt ACCEPTED+購入受付引継ぎを原子確定。成立TXで配送先をorder_delivery_pii_recordsへ転記した後、同じTXでcheckouts.delivery_snapshotをNULLにする。成功済み応答喪失は同じOrderを返す。カート消込は購入分のみ、元版/数量確認し同じOrderの消込重複不可（同TXまたは一意消込操作）。#16の期限/補償排他：確定済みOrderを補償しない。ECで未成立終了と補償キーが永続化される前に外部解放しない。PSP通信不明は確認中、遅延与信成功はvoid、予約解除確定まで受付保持。状態不明時別キーで課金しない。
- ポイント予約/解放の業務判断の正本は要求元（今回はEC）。PO合意によりポイントからECへ都度逆向きGETは設けない。Attemptのpoint_reservation_decisionはNOT_REQUIRED（0pt）またはRESERVATION_ALLOWED（購入受付ACTIVE、固定ptと予約操作キー永続化後）。未成立終了決定は当該試行のOrder成立とロック・版で排他し、補償前TXでNON_ACCEPTANCE_DECIDEDを不可逆に固定（Checkout再OPENでも旧試行復活不可）。注文成立TXでORDER_ACCEPTED、注文取消意思をCANCEL_PENDINGに固定して出荷と排他するTXでORDER_CANCELLATION_DECIDED（取消完了前から同期解放可）。NON_ACCEPTANCE_DECIDEDから成立、ORDER_ACCEPTEDから未成立補償へ進めない。ECはこのTXで操作キー/対象会員・試行・予約/成立注文参照を固定し、コミット後に用途限定M2Mでポイント予約/解除APIを呼ぶ。ポイント側はECの業務判断を信頼し、最新会員資格（新規利用時）、自己の残高/口座・予約状態/作成元・注文ID/冪等性/数量整合を自ら検証する。新規予約はEC側RESERVATION_ALLOWEDのみ、未成立解放はNON_ACCEPTANCE_DECIDEDのみ、注文取消解放はORDER_CANCELLATION_DECIDEDと正規orderIdのみ。予約応答不明は同じ予約キーで最終結果を確定させる（未成立決定後も結果確定目的の同一キー再送だけ可。未実行だった場合に予約が生じても直ちに同一補償キーで解除）。ポイント側は同一キー/試行の成功または確定業務拒否を口座ロック下に永続化し、遅延要求が先に確定した結果を反転しない。空の検索結果だけで未実行確定としない。成功なら同一予約を解放、確定拒否なら補償不要、依存不明なら追跡継続。解除/確定拒否確認前に受付・旧試行を終えず、新規予約/別キーでの再試行をしない。ポイント側が通知遅延だけで自動的に解放することも不可。将来別チャネルを追加する場合は要求元ごとに用途限定資格/予約作成元を明示、チャネルごとに逆向きAPIを増設しない。退会静穏確認の用途限定GETは別の分散閉鎖契約なので維持。
- Order取消は本人のACCEPTED段階のみ、出荷準備開始とロック・版で排他。CANCEL_PENDINGを永続化後PSP void/在庫・ポイント解放。全結果確定CANCELLED＋OrderCancelled Outbox。一部取消・管理例外取消・分割出荷は未合意のため不可。スタッフはPREPARINGに進め、shipを受けるとSHIPPING_PENDING・shipmentId・操作キーを固定。capture必要時成功→ポイント予約保証→在庫出荷の全条件確認→確定税額・明細/Shipment CONFIRMED・Order SHIPPED・Outbox OrderShippedを同一TXで保存。実出荷指示は成立後。物流連携は初期対象外のため、配送完了（DELIVERED）を管理担当者が確認後に記録する候補。注文受付を閉じるのは配送完了・補償等の全取引完了時であり、単なる出荷だけでは退会許可にしない。元領収書は配送完了を待たず出荷確定後発行。期限切れ・明確拒否はPAYMENT_ATTENTION、運用判断、新たなオーソリ/別カード自動請求なし。capture成功後の出荷不可は復旧/補償を追跡し財務事実を無視しない。ポイント消費/付与・売上計上はOutboxの非同期契約。 
- ERDの税/金額列名は業務上の確定値を意味し、APIレスポンスの表示整形と分離。原価はECに保持しない。orderSequenceを持つOutboxは#19、受信者はOrderAcceptedでポイント予約を注文へ固定。商品/在庫/会員/ポイント/模擬PSP候補詳細との最終契約を実装前に突合する。

UC48/49のShipment応答は出荷業務日・版と全確定shipment_lines（PRODUCTおよび最大1件SHIPPING）のDomain業務属性を返す。未確定の明細を生成せず、CONFIRMED前は空配列、出荷確定時刻/業務日はnull。未確定の従来amountsは見積値を含む。経路別権限・対象確認は維持し、配送PII・PSP/在庫側処理ID・操作者・ケース参照・処理権は公開しない。表示項目の選択はBFFが担う。状態CAPTURED等の既存内部状態と公開状態の対応は別途確定し、本設計では公開列挙値を変更しない。

## 4. 返品・証憑・個人情報

```mermaid
erDiagram
  ec_orders ||--o{ order_returns : returns
  order_returns ||--|{ order_return_lines : includes
  shipment_lines ||--o{ order_return_lines : original
  order_returns ||--o{ return_finance_operations : processes
  order_returns ||--o{ return_restock_operations : processes
  ec_orders ||--o{ transaction_documents : evidence
  order_returns o|--o{ transaction_documents : refund_note
  ec_orders ||--o{ privacy_erasure_cases : tracks
```

| 表 | PK/FK・主な列 | 制約 |
|---|---|---|
| order_returns | id PK, order_id FK, member_id, status, requested_at, reason, requester_kind, verified_case_id NULL, inspected_by NULL, decided_at NULL, decision_reason NULL, version | REQUESTED/APPROVED/REJECTED/CANCELLED/REFUND_PENDING/REFUNDED/COMPLETED。本人の出荷日から14日、代理はケース・理由必須、旧IDの購入を復活させない。金額/数量確定後取消不可。 |
| order_return_lines | (return_id,line_id) PK/FK, (original_shipment_id,original_shipment_line_id) 複合FK, requested_qty, approved_qty NULL, resellable_qty NULL, inspection_reason NULL, allocated_gross/discount/charge/tax/net/used_pt/earned_pt NULL, first_unit_ordinal NULL | 申請時元行の未返数量を仮確保、pending+確定合計<=元数量、原行ロック。一部承認で差分を解放、返金確定時の固定通番/累積差（#17/#19）を注文内金融確定順に固定。再販可<=実受領承認数。 |
| return_finance_operations | id PK, return_id FK, capture_id NULL, merchant_refund_reference UK, psp_refund_id NULL, amount/tax/point snapshot, state, operation_key UK, lease/version | 同一returnの返金処理は一意、0円はPSPなし。元captureに対する確定/不明累計上限、外部結果を永続追跡。 |
| return_restock_operations | id PK, return_id UK FK, original_shipment_id, inventory_return_id NULL, state, operation_key UK, lease/version | 再販可数量のみ、返金と独立状態、再販不可品の在庫増なし。 |
| transaction_documents | id PK, document_number UK, order_id FK, return_id NULL FK, kind, source_version, state, storage_key NULL UK, sha256 NULL, byte_size NULL, frozen_payload, generated_at NULL, retention_until | ORIGINAL_RECEIPTは出荷確定1件、REFUND_STATEMENTは金融返品確定取引1件（部分UNIQUE）。PENDING/READY/FAILED、READYのPDFハッシュ・内容・番号不変、元領収書を差替えない。原本をprivate保存。 |
| privacy_erasure_cases | id PK, order_id FK, verified_case_reference UK, requested_by, reason_code, state, occurred_at, version | 担当・本人確認・対象・保全判断の監査。消去前のPIIを複製しない。 |
| order_privacy_holds | hold_id PK, order_id FK, reason_code, opened_at, released_at NULL, actor_ref | 保全中は自動マスク禁止、監査・期限運用、解決理由。直接DB調整を一般UIに露出しない。 |

- 注文照会/検索/更新応答のOrder.linesはCheckoutLineではなくOrderLine（lineIdは永続注文明細ID）。元出荷がCONFIRMEDになった商品のみ、同注文唯一のshipment内の `shipment_lines.source_order_line_id` から一意に解決した `shipmentLineId` を返す。未出荷・結果未確定時NULL、送料行は顧客の商品選択明細に含めず元商品行に対応させない。出荷行は注文明細と別ID、APIで取得したshipmentLineIdを返品申請のoriginalLineIdに渡し、ECは指定orderId→唯一の確定shipment→同shipmentのPRODUCT行の所属・残数量を検証（他注文/未確定/送料を拒否）。DBの複合PK/FKと原配賦を維持、明細IDの同一性を仮定しない。
- 返品は出荷済Orderの別集約。申請時に元明細ロック、確定返品＋申請中/承認中の数量で超過防止、本人は期限内、スタッフの例外は本人確認済ケース・理由・対象確認。退会済み本人にログイン復活を許さず、窓口の代理のみ。申請取消/却下は金融操作前のみ仮確保を解放。一部承認は現品検品・再販可数量と理由を固定。承認後は金額/数量の上書きなし。 
- 金融返品は同じOrderで一件ずつ開始する。元注文/明細ロック下で先行金融処理が結果不明または未確定なら他の承認済返品の金融操作を開始せず待機し、次の固定通番は金融開始前に一意に割り当てて元金額を永続化する。先行の拒否も同一返品処理内の原因対応が確定するまで次の通番を使わない。これにより固定返金額と金融確定イベント順がずれない。検品・申請・独立した再入庫作業まで直列化する必要はない。元SKU明細数量Q・元確定ポイントPは固定通番に均等整数配賦、F(k)=floor(P/Q)×k+min(k,P mod Q)、既済kに対し今回nはF(k+n)-F(k)。同一の元金額/税/値引/付与の固定配賦を参照し当日ルール再計算なし。送料返金は#18の自己都合なし、店舗都合全返品は元送料返金、部分返品で送料無料閾値を超えなくても追加徴収なし。元capture上限を未確定も含め検証、PSPは確定額>0のみ同一キーで要求。再販可量は在庫専用APIへ、金融/入庫は別の永続操作。金融成功時に返金明細発行指示＋ReturnRefunded Outboxを同一TXで保存。入庫不明でも金融事実・証憑を遅らせない、状態COMPLETEDは必要処理確定後。ポイント/基幹の非同期反映は独立。全返品でも元Order/元領収書を破壊更新しない。
- 元領収書はEC出荷確定後に原本PDFを生成、基幹連携を待たない。返品は独立の返金明細。採用済み税率・確定金額・発行者情報・不変番号・hashを固定し、ストレージ成功/DB応答喪失時は同一object key/hashを検証し二重発行しない。private S3/ローカルadapter、BFF経由でAPI対象認可後にストリーム。アップロード済み原本を上書きしない、URL権限を一般公開しない。通常顧客は自分の証憑、退会後は本人確認済みケースの窓口スタッフのみ。保全期間の法的根拠/詳細は#18。
- Checkoutの配送先snapshotは購入受付中（REQUESTING/OPEN/PROCESSING/FINALIZINGで成立可能な期限内）だけ必要。注文成立時の転記後、または未成立終了（EXPIRED/CANCELLED）確定TXで即時NULLにする（遅延与信等の補償が継続していても金額・操作キー・参照IDのみで復旧し、配送先を不要に保持しない）。期限切れを判定する定期処理は同じロックで終端を確定し消去する。終端状態のCheckoutは配送先NULLをCHECKし、再送・GET/PATCHもNULL、復旧処理は復元しない。法定保全は注文側の既存保全を維持し、未成立Checkoutの配送PIIには通常の保存目的がない。例外的に法的保存義務が判明した場合は権限ある運用者が必要範囲の隔離保全を別管理する（今回の通常処理の対象外）。冪等応答はリソース参照から再構成し、監査・操作payload・ログ・キャッシュに配送PIIを複製しない。退会確定時に未成立/成立済Checkoutの残存snapshotなしを確認し、残存があれば閉鎖処理内で消去・再確認する。注文配送先だけ既存90日ルールの対象。
- ECの保存配送先・保存支払手段は退会後に利用停止・削除、元注文配送先/受取人電話等のみ同一会員/注文行ロックでマスク。退会済 AND 当該注文の最終取引完了後90日 AND 未完了対応/保全/法定保持義務なし。本人会員中は利用目的上保持。専用定期処理で再評価・監査、個別削除要請は確認済ケースと必要性/保全の判断が伴う。保存する証憑・金額・明細に消去対象のPIIを再複製しない。法定証憑保存とは別。再登録新IDへ歴史を移さない。

## 5. 閉鎖・復旧・Outbox

```mermaid
erDiagram
  member_trade_gates ||--o{ member_transaction_closures : closes
  ec_operations ||--o{ recovery_replays : retried
  ec_orders ||--o{ outbox_events : emits
```

| 表 | PK/FK・列 | 制約 |
|---|---|---|
| member_transaction_closures | request_id PK（会員退会依頼ID）, member_id FK, state, member_gate_version, reason_code, quiescence_ref NULL, updated_at | PREPARED/COMMITTED/ABORTED/REJECTED。1会員同時準備最大1。Gate状態と結果同TX。永続静穏参照はポイント退会準備との連携用、旧request/別member拒否。 |
| ec_operations | id PK, client_scope, operation, idem_key_hash UK組, input_digest, external_idempotency_key, checkouts/order/return/closure id参照, kind, state, result_ref, next_attempt_at, attempt_count, lease_id/until, version, last_error_code, verified_case_reference NULL UK | 同一主体/操作/キー一意、外部call前に固定、成功/失敗/upload/通知結果を記録。短いDB claimでlease、外部通信中ロックなし。旧leaseの応答を結果観測に止める。INDEX(state,next_attempt_at)。 |
| recovery_replays | replay_id PK, operation_id FK, actor_ref, verified_case_reference, reason_code, request_key UK, state, created_at, updated_at | 操作原本の同一外部キーでのみ、任意金額変更・別キー請求禁止。MFA・結果不明の復旧・運用注意。 |
| outbox_events | event_id PK UUID, order_id FK, order_sequence, business_key UK, event_type, schema_version, payload immutable, occurred_at, state, attempt_count, next_attempt_at, lease_id/until, sent_at, last_error_code | UNIQUE(order_id,order_sequence)、sequence連続、業務TXと同時、旧先行未送信を追い越さずclaim/ack後SENT、同一ID/key/payload再送。PII/原価/カード秘密なし。 |

会員prepareは member_trade_gates をロック、購入/返品/返金/住所・支払手段変更・補償の未完了を検査。先行購入ありならREJECTED+409と理由。準備先行ならPREPAREDと永続静穏参照を同TXで作り、新規購入等を阻止。会員基盤の確定後にcommitでCLOSEDへ、旧ID保存先・PSP保存手段の無効化を永続操作で追跡。失敗しても閉鎖を復活しない。未確定abortだけACTIVEへ復帰。時間切れ自動解除なし、異なるrequestId/旧abort/遅延prepareを拒否。結果照会・同キー再送。ポイントサービスには用途限定 point.ec.closure.read で GET /member-transaction-closures/{requestId} を認可し、会員基盤が退会確定する前の準備状態・memberId・静穏参照を確認させる（PIIなし、変更不可）。退会後の正当な返品は確認済み窓口に限定し通常購入Gateは閉鎖のまま。

ECの復旧は#16の単一ジョブ＋#18の返品・PII処理を用途別状態から回収、別の分散ジョブ基盤なし。時間到来の復旧可能操作に短い処理権を付与→外部照会/再送→現在の権利と版・業務状態を再検証して更新。期限超過後遅延成功は補償、未送信/不明/明確失敗を区別。手動リカバリは担当スタッフのMFA・理由・確認済み運用ケース参照（verifiedCaseReference）を必須とし、元外部キーを維持。デモではケース管理システムを別途構築せず、操作詳細と社内運用記録を照合した権限ある担当者が、対象OperationIdに対応するケース参照をBFFから入力・確認する（外部ケースの真正性は担当者の確認責任であり、単なる入力を独立した外部検証とみなさない）。ECはOperationIdと対象/actor権限・復旧可能状態を再照合し、ec_operations行ロック下で最初の確認済み参照を同一TXで固定（参照は1操作だけに割当、NULL許容UNIQUE）、既に異なる参照や他操作に結び付いた参照は409、対象不許可403、空/不正参照400/422。受付のたびにrecovery_replaysへ参照・actor・理由・時刻を保存し、同じ操作の再試行は同じケース参照、異なる入力の冪等キーは409。自動復旧にはケース参照を求めない。ケース参照は不透明な非PII文字列（1〜200文字）とし、操作の任意変更権限にはしない。KafkaのDLT/基幹復旧は基幹側#19の専用APIでありECの復旧とは別。Outbox producerのat-least-once、連続sequence、原価なし・旧PIIなしは#19。新規注文/出荷/返品金融確定を元イベントとして同一TXで保存する。

### 復旧対象の例（UC62〜65）

PSPオーソリが成功した可能性がある状態で応答を喪失した場合、ec_operationsには元のattempt/authorize操作ID・キー・結果不明状態を保存する。ECの既存定期処理が同一キーでPSPを照会し、結果が成功なら注文成立条件/期限を再確認、期限後の成功なら取消補償、明確失敗なら補償・解除を進める。自動復旧に失敗し運用対応が必要ならスタッフが操作一覧から同じ操作を再試行する。新しい決済/返金キーを任意発行したり、金額・注文状態を強制変更したりしない。在庫解除・出荷・返品入庫・PDF発行の結果不明にも同じ枠を使う。基幹のKafka DLT復旧APIとは独立する。

## 6. 受入と残りの設計ゲート

- #54/#55/#58/#60：商品レプリカ鮮度・売止め・代表SKU/カテゴリ・価格有効期間、参考価格と精算、税率別端数/ポイント・返金の不変条件。
- #72/#73/#76/#77/#79/#80：匿名引継ぎ、本人確認・Checkout期限/一括引当、退会受付競合、同一試行・固定請求・全額point、失敗補償、出荷/取消競合、capture/在庫不明。
- #95/#97/#100/#101/#103：返品数量排他・部分承認/返金、元配賦・金融/入庫/非同期の独立、証憑不変、所有者/退会後代理/法定保全、90日マスクと新規返品との競合、成立・期限切れ・取消・補償中のCheckout配送先消去（同一TX/再送/退会後残存なし）、手動復旧のMFA/ケース参照欠落・対象不一致の拒否と監査。
- #106：Outbox crash/retry/重複/sequence/別consumer group。#83/#103実基盤E2E。全詳細設計のPO承認、最新依存、独立DB/Harness/CI/認証認可を満たしてから業務実装。各基盤候補と最終契約は承認前に照合する。
