# ECバック 物理ERD（詳細）

正本IDの物理型 `uuid`、小文字ハイフン付き36字のAPI/イベント表記、新規単独PKの原則UUIDv7（既存参照はそのまま）は[共通識別子契約 #155](ORDER_EVENT_ID_CONTRACT.md)を参照。業務キー・外部ID・相関ID等は既存契約を維持し、UUIDの大小はsequenceの代用にしない。

[全体の業務・TX・制約](EC_DATA_MODEL.md) ／ [UC/API](EC_API_ERD_USECASES.md)

各図はレビューしやすいよう業務群で分割している。別図に出る関連表はPKのみの参照用スタブ（本体は該当図を参照）。PK/FK/UKは列単位、複合キー・部分UNIQUE・NULL条件は図下およびEC_DATA_MODEL.mdを正本とする。物理表名はPO合意により複数形snake_case、Domainクラスは単数形。公開投影はPG論理レプリケーションの送受信で同一のスキーマ・テーブル名を使用し、#131で商品基盤の命名・列型と同時に確定する。型はPostgreSQL、UUID・日時、金額・数量はbigint、上限付き文字列はVARCHAR(n)。

## 1. 共通マスタ公開投影・EC商品掲載

公開投影は商品マスタ#116の公開テーブルと列型/PKを合わせる。ECのローカル表はread-only subscriberを参照するが、マスタ本体DBにFKを張らない。

```mermaid
erDiagram
  products ||--o| ec_products : published
  skus ||--o| ec_skus : lists
  ec_products ||--o{ ec_skus : contains
  ec_skus ||--o{ ec_prices : prices
  ec_categories o|--o{ ec_categories : parent
  ec_products ||--o{ ec_category_links : categorizes
  ec_categories ||--o{ ec_category_links : includes
  ec_products ||--o{ ec_image_links : links
  catalog_images ||--o{ ec_image_links : image
  products {
    uuid id PK
    varchar(64) code UK
    varchar(200) name
    uuid brand_id
    uuid category_id
    varchar(16) status
    bigint version
    timestamptz updated_at
  }
  skus {
    uuid id PK
    uuid product_id
    varchar(64) code UK
    varchar(13) jan
    varchar(64) color
    varchar(64) size
    uuid tax_classification_id
    bigint standard_price_yen
    varchar(16) standard_price_type
    boolean point_earn_allowed
    boolean point_redeem_allowed
    varchar(16) status
    bigint version
    timestamptz updated_at
  }
  brands {
    uuid id PK
    varchar(64) code UK
    varchar(100) name
    varchar(16) status
    bigint version
    timestamptz updated_at
  }
  product_categories {
    uuid id PK
    varchar(64) code UK
    varchar(100) name
    uuid parent_id
    varchar(16) status
    bigint version
    timestamptz updated_at
  }
  tax_classifications {
    uuid id PK
    varchar(64) code UK
    varchar(100) name
    varchar(16) status
    bigint version
    timestamptz updated_at
  }
  tax_rates {
    uuid id PK
    uuid tax_classification_id
    varchar(16) sales_form
    integer rate_bps
    date effective_from
    date effective_to
    bigint version
    timestamptz updated_at
  }
  replication_heartbeats {
    varchar(64) stream PK
    bigint watermark
    timestamptz published_at
  }
  ec_products {
    uuid id PK
    uuid master_product_id UK
    varchar(150) title
    varchar(5000) description
    varchar(32) status
    timestamptz published_from
    timestamptz published_to
    uuid representative_sku_id
    bigint version
  }
  ec_skus {
    uuid ec_product_id PK, FK
    uuid sku_id PK, UK
    boolean sell_enabled
    boolean point_earn_allowed
    boolean point_redeem_allowed
    varchar(32) state
    bigint version
  }
  ec_prices {
    uuid price_id PK
    uuid ec_product_id FK
    uuid sku_id FK
    bigint amount
    varchar(16) price_type
    timestamptz effective_from
    timestamptz effective_to
    bigint version
  }
  ec_categories {
    uuid id PK
    uuid parent_id FK
    varchar(50) code UK
    varchar(100) name
    integer display_order
    varchar(32) state
    bigint version
  }
  ec_category_links {
    uuid ec_product_id PK, FK
    uuid category_id PK, FK
  }
  catalog_images {
    uuid id PK
    varchar(256) object_key UK
    varchar(32) mime_type
    bigint size_bytes
    varchar(64) sha256
    varchar(32) state
    timestamptz created_at
  }
  ec_image_links {
    uuid ec_product_id PK, FK
    uuid image_id PK, FK
    integer position PK
    uuid sku_id
  }
```

複合FK ec_prices(ec_product_id,sku_id)→ec_skus。同一SKUのEC掲載は一件（sku_id UNIQUE）。代表SKU/画像SKUは同一商品所属、代表未設定はDRAFTのみ。商品、SKU、税等の投影はローカルに届いた公開列だけ、原価なし。投影の型は#116/#131確定DDLを正本とし、本図の候補値と合わせる。価格期間重複・親カテゴリ循環・画像位置一意はEC_DATA_MODEL.md参照。

## 2. カート・配送先・支払手段

BFF経由、外部会員/PSP IDはuuid参照。匿名能力証明はdigestのみ。

```mermaid
erDiagram
  carts ||--o{ cart_items : contains
  carts ||--o| cart_claims : claimed
  member_trade_gates ||--o{ delivery_addresses : owns
  member_trade_gates ||--o| ec_payment_customers : maps
  ec_payment_customers ||--o{ ec_payment_methods : stores
  carts {
    uuid id PK
    uuid owner_member_id
    varchar(64) capability_hash
    varchar(32) capability_key_version
    varchar(32) state
    bigint version
    timestamptz created_at
    timestamptz updated_at
  }
  cart_items {
    uuid cart_id PK, FK
    uuid sku_id PK
    bigint quantity
    bigint line_version
  }
  cart_claims {
    uuid claim_id PK
    uuid cart_id FK, UK
    uuid member_id
    timestamptz claimed_at
  }
  member_trade_gates {
    uuid member_id PK
    varchar(32) state
    uuid active_closure_id
    bigint version
  }
  delivery_addresses {
    uuid address_id PK
    uuid member_id FK
    varchar(100) recipient_name
    varchar(10) postal_code
    varchar(20) prefecture
    varchar(100) city
    varchar(150) address_line1
    varchar(100) address_line2
    varchar(32) phone
    bigint version
    timestamptz updated_at
  }
  ec_payment_customers {
    uuid member_id PK, FK
    uuid merchant_reference UK
    uuid psp_customer_id UK
    varchar(32) status
    varchar(128) operation_key UK
  }
  ec_payment_methods {
    uuid id PK
    uuid member_id FK
    uuid psp_method_id UK
    varchar(32) state
    varchar(24) display_brand
    varchar(4) display_last_four
    varchar(128) operation_key UK
  }
```

匿名のowner_member_id NULL、会員所有後はcapability_hash/key_versionを無効化。cart_claims.cart_id UNIQUE、member_id本人照合。address_line2 NULL可、退会時保存配送先/PSP手段の停止・削除は別操作。PSPの生token/PAN/CVCは列なし。

## 3. 購入受付・Checkout・決済試行

外部APIをDB TX中に呼ばず、操作キーを事前保存。購入受付と会員退会を同一Gate行で排他。

```mermaid
erDiagram
  member_trade_gates ||--o{ purchase_admissions : gates
  carts ||--o{ checkouts : starts
  checkouts ||--o| purchase_admissions : admitted
  checkouts ||--|{ checkout_lines : contains
  checkouts ||--o{ payment_attempts : retries
  member_trade_gates {
    uuid member_id PK
    varchar(32) state
    uuid active_closure_id
    bigint version
  }
  carts {
    uuid id PK
  }
  purchase_admissions {
    uuid admission_id PK
    uuid member_id FK
    uuid checkout_id FK, UK
    uuid order_id UK
    varchar(32) state
    varchar(128) operation_key
    bigint version
  }
  checkouts {
    uuid id PK
    uuid cart_id FK
    uuid member_id
    bigint cart_version
    varchar(32) state
    uuid inventory_reservation_id UK
    timestamptz expires_at
    jsonb delivery_snapshot
    bigint requested_points
    uuid quote_id
    bigint quote_version
    bigint gross_yen
    bigint tax_yen
    bigint net_yen
    bigint discount_yen
    bigint shipping_yen
    bigint charge_yen
    timestamptz created_at
    bigint version
  }
  checkout_lines {
    uuid checkout_id PK, FK
    uuid line_id PK
    uuid cart_id
    uuid sku_id
    bigint quantity
    bigint cart_line_version
    uuid common_category_id
    varchar(200) category_name
    varchar(200) sku_name
    bigint product_version
    uuid price_version_id
    uuid tax_version_id
    varchar(200) point_rule_version
    bigint unit_price_yen
    varchar(16) price_type
    integer quote_tax_rate_bps
    boolean common_point_earn_allowed
    boolean common_point_redeem_allowed
    boolean ec_point_earn_allowed
    boolean ec_point_redeem_allowed
    bigint gross_yen
    bigint discount_yen
    bigint charge_yen
    bigint tax_yen
    bigint net_yen
    bigint earned_points
  }
  payment_attempts {
    uuid id PK
    uuid checkout_id FK
    uuid order_candidate_id UK
    varchar(32) state
    uuid quote_id
    bigint quote_version
    bigint charge_yen
    bigint points
    uuid payment_method_id
    uuid psp_authorization_id
    uuid point_reservation_id
    varchar(32) point_reservation_decision
    jsonb external_operation_keys
    uuid process_lease_id
    timestamptz process_lease_until
    bigint version
    timestamptz created_at
  }
```

CheckoutのOPEN前はreservation/expires/delivery未確定可。delivery_snapshotは配送先スキーマで検証し、COMPLETED/EXPIRED/CANCELLEDへの遷移TXでNULL（成立は注文配送先への転記と同TX、未成立終端は補償中も不要）。CHECKで終端stateのsnapshot NULLを保証。外部参照はFKなし。payment_attemptsの稼働中1件は部分UNIQUE。point_reservation_decisionはNOT_REQUIRED/RESERVATION_ALLOWED/NON_ACCEPTANCE_DECIDED/ORDER_ACCEPTED/ORDER_CANCELLATION_DECIDED、成立・非成立・取消決定の不可逆条件・ECのローカルTX/外部呼出し契約はEC_DATA_MODEL.md §3参照。商品ID/版・価格/税/ポイント版、共通分類ID/名称・SKU名称は同じ固定見積のsnapshot。見積前の選択情報と未確定列の永続化方式は実装設計で決める（[#482 PO承認](https://github.com/netakiryosuke/retail-commerce-platform/pull/482#pullrequestreview-6590439180)）。Checkoutと受付の新規生成を同一TXに置く。

## 4. 注文明細・出荷・配送PII

成立済み注文の報酬・金額は不変。出荷明細は元注文の明細と送料区分を持つ。

```mermaid
erDiagram
  checkouts ||--o| ec_orders : completes
  payment_attempts ||--o| ec_orders : accepts
  ec_orders ||--|{ order_lines : contains
  ec_orders ||--o| order_shipments : ships
  order_shipments ||--|{ shipment_lines : contains
  ec_orders ||--o| order_delivery_pii_records : delivers
  order_lines o|--o| shipment_lines : product_source
  checkouts {
    uuid id PK
  }
  payment_attempts {
    uuid id PK
  }
  ec_orders {
    uuid id PK
    varchar(64) order_number UK
    uuid checkout_id FK, UK
    uuid attempt_id FK, UK
    uuid member_id
    varchar(32) state
    timestamptz last_trade_completed_at
    bigint agreed_gross_yen
    bigint agreed_charge_yen
    bigint agreed_discount_yen
    bigint agreed_shipping_yen
    bigint point_total
    varchar(200) earned_rule_version
    uuid psp_authorization_id
    uuid inventory_reservation_id
    uuid point_reservation_id
    timestamptz accepted_at
    bigint version
  }
  order_lines {
    uuid order_id PK, FK
    uuid line_id PK
    uuid source_checkout_line_id
    uuid sku_id
    uuid common_category_id
    varchar(200) category_name
    varchar(200) sku_name
    bigint quantity
    bigint price_yen
    varchar(16) price_type
    uuid adopted_price_version_id
    integer quote_tax_rate_bps
    boolean point_earn_allowed
    boolean point_redeem_allowed
    varchar(200) point_rule_version
    bigint gross_amount
    bigint used_points
    bigint allocated_discount
    bigint charge_amount
  }
  order_delivery_pii_records {
    uuid order_id PK, FK
    varchar(100) recipient_name
    varchar(10) postal_code
    varchar(20) prefecture
    varchar(100) city
    varchar(150) address_line1
    varchar(100) address_line2
    varchar(32) phone
    timestamptz masked_at
  }
  order_shipments {
    uuid shipment_id PK
    uuid order_id FK, UK
    varchar(32) state
    uuid capture_id UK
    uuid inventory_shipment_id
    varchar(200) operated_by
    timestamptz shipped_at
    date operational_date
    bigint gross_yen
    bigint discount_yen
    bigint charge_yen
    bigint tax_yen
    bigint net_yen
    bigint earned_points
    bigint version
  }
  shipment_lines {
    uuid shipment_id PK, FK
    uuid line_id PK
    uuid source_order_line_id
    varchar(16) line_type
    uuid sku_id
    uuid common_category_id
    varchar(200) sku_name
    varchar(200) category_name
    bigint quantity
    bigint gross_yen
    bigint discount_yen
    bigint charge_yen
    bigint tax_yen
    bigint net_yen
    integer tax_rate_bps
    bigint used_points
    bigint earned_points
    varchar(200) earn_rule_version
  }
```

出荷明細は（shipment_id,line_id）PKに明確化し、PRODUCTは元注文行参照、SHIPPINGは元注文行/商品SKUがNULLでもよい独立行（1出荷1送料行最大、#19のlineType）。商品の元行は同じorder所属、商品行の元行重複禁止。会員IDは外部FKなし。マスク後、配送PIIの業務属性のみNULL/マスク値（mask済みと識別）で保持。

## 5. 返品・再入庫・証憑・個人情報保全

返金と再入庫は別状態、元売上/元PDFを変更しない。返品金融開始を注文単位で直列化。

```mermaid
erDiagram
  ec_orders ||--o{ order_returns : returns
  order_returns ||--|{ order_return_lines : includes
  shipment_lines ||--o{ order_return_lines : original
  order_returns ||--o{ return_finance_operations : processes
  order_returns ||--o| return_restock_operations : restocks
  ec_orders ||--o{ transaction_documents : evidence
  order_returns o|--o{ transaction_documents : refund_statement
  ec_orders ||--o{ privacy_erasure_cases : tracks
  ec_orders ||--o{ order_privacy_holds : retains
  ec_orders {
    uuid id PK
  }
  shipment_lines {
    uuid shipment_id PK
    uuid line_id PK
  }
  order_returns {
    uuid id PK
    uuid order_id FK
    uuid member_id
    varchar(32) status
    timestamptz requested_at
    varchar(1000) reason
    varchar(32) requester_kind
    varchar(200) verified_case_id
    varchar(200) inspected_by
    timestamptz decided_at
    varchar(200) decision_reason
    bigint version
  }
  order_return_lines {
    uuid return_id PK, FK
    uuid line_id PK
    uuid original_shipment_id FK
    uuid original_shipment_line_id FK
    bigint requested_qty
    bigint approved_qty
    bigint resellable_qty
    varchar(200) inspection_reason
    bigint allocated_gross
    bigint allocated_discount
    bigint allocated_charge
    bigint allocated_tax
    bigint allocated_net
    bigint allocated_used_pt
    bigint allocated_earned_pt
    bigint first_unit_ordinal
  }
  return_finance_operations {
    uuid id PK
    uuid return_id FK
    uuid capture_id
    uuid merchant_refund_reference UK
    uuid psp_refund_id
    bigint amount
    bigint tax_yen
    bigint returned_points
    bigint revoked_points
    varchar(32) state
    varchar(128) operation_key UK
    uuid lease_id
    timestamptz lease_until
    bigint version
  }
  return_restock_operations {
    uuid id PK
    uuid return_id FK, UK
    uuid original_shipment_id
    uuid inventory_return_id
    varchar(32) state
    varchar(128) operation_key UK
    uuid lease_id
    timestamptz lease_until
    bigint version
  }
  transaction_documents {
    uuid id PK
    varchar(64) document_number UK
    uuid order_id FK
    uuid return_id FK
    varchar(32) kind
    bigint source_version
    varchar(32) state
    varchar(256) storage_key UK
    varchar(64) sha256
    bigint byte_size
    jsonb frozen_payload
    timestamptz generated_at
    date retention_until
  }
  privacy_erasure_cases {
    uuid id PK
    uuid order_id FK
    varchar(200) verified_case_reference UK
    varchar(200) requested_by
    varchar(200) reason_code
    varchar(32) state
    timestamptz occurred_at
    bigint version
  }
  order_privacy_holds {
    uuid hold_id PK
    uuid order_id FK
    varchar(200) reason_code
    timestamptz opened_at
    timestamptz released_at
    varchar(200) actor_ref
  }
```

複合FK order_return_lines(original_shipment_id,original_shipment_line_id)→shipment_lines。同一元注文の行のみ、申請時数量予約・承認数量/固定通番/額は確定後不変。処理結果不明の原返金操作は新キー禁止。返金操作は履歴保持し同一返品で成功1件以下。証憑のkindごと部分UNIQUE（ORDER_IDで原本1、RETURN_IDで返金明細1）、storage_key/hashはREADY時必須。保全・マスク監査に生PIIを複製しない。

## 6. 会員取引受付閉鎖・外部操作復旧・Outbox

外部の資格・取引IDは検証済資格情報で確認し、EC操作の履歴・結果のみ持つ。

```mermaid
erDiagram
  member_trade_gates ||--o{ member_transaction_closures : closes
  ec_operations ||--o{ recovery_replays : retries
  ec_orders ||--o{ outbox_events : emits
  member_trade_gates {
    uuid member_id PK
  }
  ec_orders {
    uuid id PK
  }
  member_transaction_closures {
    uuid request_id PK
    uuid member_id FK
    varchar(32) state
    bigint member_gate_version
    varchar(200) reason_code
    uuid quiescence_ref
    timestamptz updated_at
  }
  ec_operations {
    uuid id PK
    varchar(128) client_scope
    varchar(64) operation
    varchar(64) idem_key_hash
    varchar(64) input_digest
    varchar(128) external_idempotency_key
    uuid checkout_id
    uuid order_id
    uuid return_id
    uuid closure_request_id
    varchar(200) kind
    varchar(32) state
    varchar(200) result_ref
    timestamptz next_attempt_at
    integer attempt_count
    uuid lease_id
    timestamptz lease_until
    bigint version
    varchar(200) last_error_code
    varchar(200) verified_case_reference UK
  }
  recovery_replays {
    uuid replay_id PK
    uuid operation_id FK
    varchar(200) actor_ref
    varchar(200) verified_case_reference
    varchar(200) reason_code
    varchar(128) request_key UK
    varchar(32) state
    timestamptz created_at
    timestamptz updated_at
  }
  outbox_events {
    uuid event_id PK
    uuid order_id FK
    bigint order_sequence
    varchar(200) business_key UK
    varchar(32) event_type
    integer schema_version
    jsonb payload
    timestamptz occurred_at
    varchar(32) state
    integer attempt_count
    timestamptz next_attempt_at
    uuid lease_id
    timestamptz lease_until
    timestamptz sent_at
    varchar(200) last_error_code
  }
```

ec_operations UNIQUE(client_scope,operation,idem_key_hash)、操作と元対象参照は整合させる。結果不明のまま別キー起動不可。recovery_replaysは担当者による元操作再試行の記録、Kafka DLTとは別。ec_operations.verified_case_referenceはNULL許容UNIQUE、最初の手動受付で操作に固定。同一操作に対応する参照のみrecovery_replaysへ監査保存、MFA/権限・ケース照合必須。OUTBOX UNIQUE(order_id,order_sequence)、順序連続、event_id/business_key/payload不変。閉鎖準備は会員単位で1件に排他、旧ID復活不可。

