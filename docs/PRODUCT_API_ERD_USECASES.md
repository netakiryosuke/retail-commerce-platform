# 商品マスタ基盤 詳細設計候補：ユースケース・ApplicationService・API・ERD

[Issue #116](https://github.com/netakiryosuke/retail-commerce-platform/issues/116) ／ [#15業務設計](PRODUCT_PRICE_TAX_INVENTORY.md) ／ [会員設計で合意した共通基準](MEMBER_API_ERD_USECASES.md) ／ [API定義書一覧](api/product/README.md) ／ [OpenAPI](api/product.openapi.json)

#17のポイント商品制約と#19の原価参照契約は設計候補の整合を取り、両IssueのPO承認前に業務実装は開始しない。商品マスタは店舗・EC共通で、EC固有の掲載、ささげ、代表SKU、販売価格、閲覧カテゴリ、在庫、注文、税額計算を所有しない。商品基盤は独立DB。ECに公開する情報のみ一方向PG論理レプリケーション、原価は別テーブル・基幹用途限定API。以下はPOレビュー前の設計案。

## 1. ユースケース図とクラス境界

```mermaid
flowchart LR
  A["商品マスタ担当"]
  C["分類・ブランド担当"]
  T["税率管理担当"]
  K["原価管理担当"]
  E["ECの管理BFF（共通マスタ参照）"]
  CORE["基幹Consumer"]
  I["在庫基盤 M2M"]
  subgraph P["商品マスタ基盤"]
    subgraph PA["商品サービス / ProductApplicationService"]
      U01(["UC01 商品検索"])
      U02(["UC02 商品照会"])
      U03(["UC03 商品・初期SKU登録"])
      U04(["UC04 商品更新"])
      U05(["UC05 SKU更新"])
      U06(["UC06 SKU追加"])
      U07(["UC07 SKU照会"])
      U08(["UC08 SKU廃止"])
      U09(["UC09 商品廃止"])
    end
    subgraph BA["ブランドサービス / BrandApplicationService"]
      U10(["UC10 ブランド検索"])
      U11(["UC11 ブランド照会"])
      U12(["UC12 ブランド登録"])
      U13(["UC13 ブランド更新"])
      U14(["UC14 ブランド廃止"])
    end
    subgraph CA["共通分類サービス / ProductCategoryApplicationService"]
      U15(["UC15 共通分類検索"])
      U16(["UC16 共通分類照会"])
      U17(["UC17 共通分類登録"])
      U18(["UC18 共通分類更新"])
      U19(["UC19 共通分類廃止"])
    end
    subgraph TA["税マスタサービス / TaxApplicationService"]
      U20(["UC20 税分類検索"])
      U21(["UC21 税分類照会"])
      U22(["UC22 税分類登録"])
      U23(["UC23 税分類更新"])
      U24(["UC24 税分類廃止"])
      U25(["UC25 税率版検索"])
      U26(["UC26 税率版照会"])
      U27(["UC27 税率版登録"])
      U28(["UC28 将来税率版更新"])
    end
    subgraph CO["SKU原価サービス / SkuCostApplicationService"]
      U29(["UC29 原価版検索"])
      U30(["UC30 原価版照会"])
      U31(["UC31 出荷時点原価一括照会"])
      U32(["UC32 原価版登録"])
      U33(["UC33 将来原価版更新"])
    end
  end
  A --> U01 & U02 & U03 & U04 & U05 & U06 & U07 & U08 & U09
  C --> U10 & U11 & U12 & U13 & U14 & U15 & U16 & U17 & U18 & U19
  T --> U20 & U21 & U22 & U23 & U24 & U25 & U26 & U27 & U28
  K --> U29 & U30 & U32 & U33
  E --> U01 & U02 & U07 & U10 & U11 & U15 & U16 & U20 & U21 & U25 & U26
  CORE --> U31
  I --> U07
```

業務上の主語・集約でクラスを凝集する。UCは利用目的ごとに公開業務メソッドと原則一対一（33件）、検索と単一照会、登録・変更・廃止を区別する。原価コレクションGETは権限と条件に応じて通常検索（UC29）または基幹向け厳格一括照会（UC31）へ振り分ける。ProductはSKUを内包する集約。SKUだけの処理もProductApplicationServiceで扱い、別Domain集約にしない。原価版はSKU IDで関連する別業務リソース（原価権限・非公開DB・不変期間）、TaxClassificationとTaxRateは税計算ルールを維持する凝集。クラスをCRUD・画面別に増やさない。ブランド・分類は独立で、商品から参照。ECは公開レプリカで読むためマスタDB直接アクセスせず、管理BFFだけが権限別のSpring APIへ。EC顧客の閲覧はEC基盤自身の責務。

## 2. ApplicationServiceメソッド署名

公開ApplicationServiceはMethod Security（@PreAuthorize）。外部actorは引数ではなく検証済SecurityContext。対象/操作の権限・issuer/aud/clientを確認。DomainはSpring/JWT非依存。RepositoryはDomain aggregate。ControllerはHTTP表現の変換、JSON Merge Patch適用、許可入力項目の制御。通常の表示整形はBFF、権限のない原価はAPI側で返さない。少数の検索条件は直接引数、Pageable/Page<Domain>。登録/更新はサーバーのClock、Idempotency-Key、楽観版/If-Match、状態ロックを用いる。初期に必要な署名案であり全Java実装を固定するわけではない。

| UC | クラス | メソッド署名案 | 役割・境界 |
|---|---|---|---|
| 01 | ProductApplicationService | Page<Product> search(ProductCode code, String name, BrandId brandId, CategoryId categoryId, ProductStatus status, Pageable pageable) | 共通商品検索、SKU内包、原価非公開 |
| 02 | 同上 | Product lookup(ProductId id) | 単一商品、SKU内包、原価非公開 |
| 03 | 同上 | Product register(Product product, IdempotencyKey key) | 初期SKU1件以上、一意コード/JAN/分類、原子的作成 |
| 04 | 同上 | Product update(Product product, long expectedVersion, IdempotencyKey key) | 商品許可属性、参照整合、集約版 |
| 05 | 同上 | Sku updateSku(ProductId id, Sku sku, long expectedSkuVersion, IdempotencyKey key) | SKU許可属性、税分類、標準価格、ポイント制約、集約版 |
| 06 | 同上 | Sku addSku(ProductId id, Sku sku, IdempotencyKey key) | 親商品状態・SKU一意性、集約ロック |
| 07 | 同上 | Sku lookupSku(ProductId id, SkuId skuId) | 親所属・単一SKU版確認。在庫M2MはSKU登録時の存在/所属確認専用 |
| 08 | 同上 | void retireSku(ProductId id, SkuId skuId, long expectedSkuVersion, IdempotencyKey key) | 最終有効SKUを除去しない、論理廃止 |
| 09 | 同上 | void retire(ProductId id, long expectedVersion, IdempotencyKey key) | 商品と所属SKUの原子的論理廃止、不可逆 |
| 10 | BrandApplicationService | Page<Brand> search(BrandCode code, String name, MasterStatus status, Pageable pageable) | ブランド検索、頁 |
| 11 | 同上 | Brand lookup(BrandId id) | 単一ブランド照会 |
| 12 | 同上 | Brand register(Brand brand, IdempotencyKey key) | ブランド一意コード登録 |
| 13 | 同上 | Brand update(Brand brand, long expectedVersion, IdempotencyKey key) | ブランド許可属性・版更新 |
| 14 | 同上 | void retire(BrandId id, long expectedVersion, IdempotencyKey key) | 稼働中商品が参照するブランド廃止拒否 |
| 15 | ProductCategoryApplicationService | Page<ProductCategory> search(CategoryCode code, String name, CategoryId parentId, MasterStatus status, Pageable pageable) | 共通分類検索、頁 |
| 16 | 同上 | ProductCategory lookup(CategoryId id) | 単一分類照会 |
| 17 | 同上 | ProductCategory register(ProductCategory category, IdempotencyKey key) | 分類登録、親子関係確認 |
| 18 | 同上 | ProductCategory update(ProductCategory category, long expectedVersion, IdempotencyKey key) | 分類更新、親子循環・消滅参照拒否 |
| 19 | 同上 | void retire(CategoryId id, long expectedVersion, IdempotencyKey key) | 現行商品/子が参照する分類は廃止不可 |
| 20 | TaxApplicationService | Page<TaxClassification> searchClassifications(TaxClassificationCode code, MasterStatus status, Pageable pageable) | 税分類検索、頁 |
| 21 | 同上 | TaxClassification lookupClassification(TaxClassificationId id) | 単一税分類照会 |
| 22 | 同上 | TaxClassification registerClassification(TaxClassification item, IdempotencyKey key) | 独立税分類登録 |
| 23 | 同上 | TaxClassification updateClassification(TaxClassification item, long expectedVersion, IdempotencyKey key) | 税分類許可属性・版更新 |
| 24 | 同上 | void retireClassification(TaxClassificationId id, long expectedVersion, IdempotencyKey key) | SKU参照中は廃止不可 |
| 25 | 同上 | Page<TaxRate> searchRates(TaxClassificationId id, SalesForm form, LocalDate effectiveOn, Pageable pageable) | 分類・販売形態・適用日で有効版検索 |
| 26 | 同上 | TaxRate lookupRate(TaxRateId id) | 単一税率版照会 |
| 27 | 同上 | TaxRate registerRate(TaxRate rate, IdempotencyKey key) | 改定版登録、期間境界・非重複 |
| 28 | 同上 | TaxRate updateFutureRate(TaxRate rate, long expectedVersion, IdempotencyKey key) | 未来版のみ変更、過去版不変 |
| 29 | SkuCostApplicationService | Page<SkuCost> search(SkuId skuId, Instant effectiveAt, Pageable pageable) | 原価管理権限・原価版検索 |
| 30 | 同上 | SkuCost lookup(SkuCostId id) | 原価管理権限・単一版照会 |
| 31 | 同上 | List<SkuCost> lookupEffectiveCosts(List<SkuId> skuIds, Instant occurredAt) | 基幹M2M限定、SKU集合＋出荷時点の厳格照会 |
| 32 | 同上 | SkuCost register(SkuCost cost, IdempotencyKey key) | 税抜整数円、期間重複拒否 |
| 33 | 同上 | SkuCost updateFuture(SkuCost cost, long expectedVersion, IdempotencyKey key) | 将来版のみ、採用済み版不変 |

Product登録のHTTP bodyにクライアント由来ID/版/監査時刻を含めない。Controllerは登録候補からDomain生成に必要な値へmappingし、サーバーがID/時刻を割当（Domain invariantを守る）。同様に他Aggregateでサーバー管理の項目はAPI inputに持たせない。PATCHはapplication/merge-patch+json、商品SKU配列全体を置き換えるPATCHは不可。SKUの追加・変更・廃止はProductの子URIに対する操作として同じ集約ロックで排他。PATCH/DELETEのIf-Matchは対象SKU自身の版、Product.versionも更新。POST追加はproduct親のロック・状態確認と冪等キーで排他。参照変更と有効状態の再確認は同じ短いTX。原価APIにはProduct DTOや顧客向け情報を混在させない。ProductのGETでSKUを埋込み取得する。在庫基盤のSKU登録（#118）に限り、専用M2M権限 inventory.product.read を子SKUのGETに付与して productId/skuIdの存在と所属を確認する。原価・その他マスタ検索/変更は許可せず、在庫で保持するのはSKU IDのみ。SKUの子GETは、POSTのLocation解決・単一SKU管理時のETag取得のために提供する（独立のSKU集約/別の上位コレクションは作らない）。

## 3. HTTP API定義

役割はpathで分けず、用途別scope/roleと対象認可。各権限の実名は実装でKeycloak staff client/audienceと合意し固定。文書一覧は各操作の[API定義書](api/product/README.md)。GETは0始まりpage/size、最大100、許可されたキーの安定sort（初期は業務コード＋ID、期間版は有効開始＋ID）。POSTは201/Location、PATCHは200/ETag、DELETEは204論理削除。409参照状態/重複/版競合、412 If-Match不一致、422入力・業務不変条件、401/403、依存障害503。

| リソース | HTTP操作 | 備考 |
|---|---|---|
| /products | GET, POST | 一覧・登録（商品＋初期SKU） |
| /products/{productId} | GET, PATCH, DELETE | SKU内包、変更は許可属性のみ |
| /products/{productId}/skus | POST | 同じProduct集約の追加 |
| /products/{productId}/skus/{skuId} | GET, PATCH, DELETE | SKU版、親集約ロック、所属確認、最終有効SKU除去不可 |
| /brands, /product-categories | GET, POST | 検索・登録 |
| /brands/{brandId}, /product-categories/{categoryId} | GET, PATCH, DELETE | 参照中廃止不可 |
| /tax-classifications | GET, POST | 税分類検索・登録 |
| /tax-classifications/{classificationId} | GET, PATCH, DELETE | 参照中廃止不可 |
| /tax-rates | GET, POST | 分類/販売形態/適用日検索、版の登録 |
| /tax-rates/{rateId} | GET, PATCH | 将来未適用の版のみ変更、過去版は不変 |
| /sku-costs | GET, POST | 原価版検索・作成。基幹はskuId繰り返し＋effectiveAt必須の一括照会。詳細は下記 |
| /sku-costs/{costId} | GET, PATCH | 原価管理権限、将来版修正のみ。EC資格拒否 |

原価一括照会は同じGETコレクションの条件形式で対応し、基幹M2Mに一覧無制限の閲覧・変更は禁止。要求skuIdは1〜100個・重複不可、出荷確定時刻effectiveAt必須、いずれか原価版欠損/不整合なら404/409（部分成功・0/現行値補完不可）。返却は通常のSkuCostページ表現（page=0、size=要求件数、totalElements=要求SKU数、1ページ）、原価版ID、単価、期間、SKU IDを含む。基幹で固定し、EC DB/イベントに原価を含めない。スタッフの通常検索は単SKU等の任意条件と頁、原価閲覧専用権限。POST/PATCHは原価管理専用。詳しい基幹契約は#19と同一内容で更新する（旧POST /internal/costs/lookup案を置換）。

## 4. 物理ERD（候補）

```mermaid
erDiagram
  BRAND ||--o{ PRODUCT : brand
  PRODUCT_CATEGORY ||--o{ PRODUCT_CATEGORY : parent
  PRODUCT_CATEGORY ||--o{ PRODUCT : classification
  PRODUCT ||--|{ SKU : contains
  TAX_CLASSIFICATION ||--o{ SKU : classifies
  TAX_CLASSIFICATION ||--o{ TAX_RATE : rules
  SKU ||--o{ SKU_COST : private_history
  PRODUCT {
    uuid id PK
    text code UK
    text name
    uuid brand_id FK
    uuid category_id FK
    text status
    bigint version
    timestamptz updated_at
  }
  SKU {
    uuid id PK
    uuid product_id FK
    text code UK
    text jan UK
    text color
    text size
    uuid tax_classification_id FK
    bigint standard_price_yen
    text standard_price_type
    boolean point_earn_allowed
    boolean point_redeem_allowed
    text status
    bigint version
    timestamptz updated_at
  }
  BRAND {
    uuid id PK
    text code UK
    text name
    text status
    bigint version
    timestamptz updated_at
  }
  PRODUCT_CATEGORY {
    uuid id PK
    text code UK
    text name
    uuid parent_id FK
    text status
    bigint version
    timestamptz updated_at
  }
  TAX_CLASSIFICATION {
    uuid id PK
    text code UK
    text name
    text status
    bigint version
    timestamptz updated_at
  }
  TAX_RATE {
    uuid id PK
    uuid tax_classification_id FK
    text sales_form
    int rate_bps
    date effective_from
    date effective_to
    bigint version
    timestamptz updated_at
  }
  SKU_COST {
    uuid id PK
    uuid sku_id FK
    bigint unit_cost_yen
    timestamptz effective_from
    timestamptz effective_to
    bigint version
    timestamptz updated_at
  }
  MASTER_AUDIT {
    uuid id PK
    text resource_type
    uuid resource_id
    bigint version
    text actor_ref
    text action
    text reason_code
    timestamptz occurred_at
  }
  IDEMPOTENCY_RECORD {
    text actor_scope_hash PK
    text operation PK
    text key_hash PK
    text request_digest
    uuid result_id
    text status
    timestamptz expires_at
  }
  REPLICATION_HEARTBEAT {
    text stream PK
    bigint watermark
    timestamptz published_at
  }
```

- 全表のID/一意コードは非NULL、コード不変・廃止後再利用なし。SKU JANは任意、存在時は8/13桁数値とチェックディジット、部分UNIQUE（NULL複数可）。商品内バリエーション組（正規化した色/サイズ、NULLを同値として扱う）一意、初期SKU最低1。商品/SKU status ACTIVE/RETIRED、RETIREDの新規販売不可。稼働商品には最低1有効SKU、親廃止時は全SKUを同じTXで廃止する候補。品名/ブランド/分類必須（未分類はマスタの明示値）。ブランド・分類廃止時には現役参照をロック下で検索して409。分類親NULL=root、自己/循環をトランザクションで拒否（階層変更直列化）。
- 標準価格整数円、0以上、JPY・INCLUSIVE/EXCLUSIVE、EC採用初期値に過ぎない。ポイント契約上可否は両方非NULL・デフォルトは明示して登録、SKU.versionを公開版として使う。変更版を注文時snapshotに固定（ECがさらに絞れるが緩和不可）。親ProductのversionはSKU変更時も増加、SKU個別versionも増加。
- TAX_RATE: classification FK、sales_form enum DELIVERY/TAKEOUT/DINE_IN（デモはDELIVERYのみ実装）、rate_bps整数0〜10000、JST業務日[start,end)、end NULL可、期間重複禁止。旧適用版の率・開始を変更しない。新しい将来版の登録で直前OPEN期間を同一TXで閉じて合間/重複を防ぐ（他の未来版と重複なら409）。適用済み終了日の遡及変更禁止。税率選択の欠損はEC側販売停止、経過措置の取引時判定は#16。  
- SKU_COST: sku FK、税抜JPY整数円0以上、UTC instant [from,to)、唯一の適用版。旧使用済み版の単価/開始を変更データとして認めない。将来改定は同じTXで直前OPENを閉じ新規版を登録、過去版は履歴。基幹はSKU+出荷確定時刻の版を固定。原価と税率の非重複制約は親ロック＋DB一意/チェック、必要ならPG exclusion制約を採用し実DB並行試験（拡張必須依存は理由を明記し独立レビュー）。
- 監査は追記のみ、操作主体/理由はSecurityContext・運用理由コード、原価値をログ/共通監査出力に載せない。冪等記録は入力ハッシュ/操作/キー、同じキー異なる入力409、結果本文を保存しない。外部データ不足/無効、版、重複は拒否。
- 索引候補：products(code,name,brand_id,category_id,status)、sku(product_id,code,jan,tax_classification_id,status)、categories(parent_id,status)、tax_rate(classification_id,sales_form,effective_from)、sku_cost(sku_id,effective_from)、監査(resource_type,resource_id,occurred_at)。索引は実検索・EXPLAINで必要性を確認。FKは同一基盤のみ、ECや基幹に横断FKなし。

## 5. PostgreSQL公開契約

publicationは PRODUCT、SKU、BRAND、PRODUCT_CATEGORY、TAX_CLASSIFICATION、TAX_RATE、REPLICATION_HEARTBEAT の公開テーブル/列を明示し、SKU_COST・監査・冪等記録は絶対に対象外。商品コード、分類、ブランド、SKU/JAN、色サイズ、状態、標準価格（税区分）、税分類と税率版、SKU点制約/版のみ。専用発行/購読運用資格情報・別DB/別ロール、EC runtimeにレプリケーション権限とマスタ接続権を与えない。購読テーブルはEC runtime read-only、EC固有の販売情報と分ける。初回全テーブルready＋heartbeat確認、通常の許容遅延案10秒以内、60秒超/初期未完/必要版なし/同期障害時は新規販売・価格確定を止める（具体閾値は試験でPO確認）。既存成立注文の確定スナップショットを変更しない。DDLはsubscriber先行の段階変更、同一クラスタ内slot作成/初期コピーは実PGで試験。原価テーブルをpublicationへ追加する変更は重要セキュリティレビュー対象。#53の受入として書込拒否、同期停止・再開・初期コピー、列情報漏洩/権限分離を検証。

## 6. 受入・依存

- #50 Product/SKU/Brand/ProductCategory/原価版の集約・Domain不変条件/DB/実並行検査。
- #51 税分類/税率、改定境界・NULL/報告、重複拒否、過去版固定。
- #53 公開レプリケーション、#57 管理画面、#105 基幹原価API。
- #17ポイント制約、#19原価時点と公開契約承認、#116のPO設計レビュー完了を先行。基盤単独起動の#47は業務契約なしで別に進められる。
- 全APIの権限別認可、他ID/所属違い、認証なし・不正issuer/aud・EC原価アクセス拒否。POST重複、PATCH JSON Merge Patch・ETag、廃止の再送と参照競合、期間並行登録、実DB制約、Domain/Repository境界、公開レプリカと行レベルの非公開原価。日付跨ぎの版選択を実ケースで検証する。
