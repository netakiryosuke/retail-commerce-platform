# 商品マスタ基盤 詳細設計候補：ユースケース・ApplicationService・API・ERD

[Issue #116](https://github.com/netakiryosuke/retail-commerce-platform/issues/116) ／ [#15業務設計](PRODUCT_PRICE_TAX_INVENTORY.md) ／ [会員設計で合意した共通基準](MEMBER_API_ERD_USECASES.md) ／ [API定義書一覧](api/product/README.md) ／ [OpenAPI](api/product.openapi.json)

#17のポイント商品制約と#19の原価参照契約は設計候補の整合を取り、両IssueのPO承認前に業務実装は開始しない。商品マスタは店舗・EC共通で、EC固有の掲載、ささげ、代表SKU、販売価格、閲覧カテゴリ、在庫、注文、税額計算を所有しない。商品基盤は独立DB。ECに公開する情報のみ一方向PG論理レプリケーション、原価は別テーブル・基幹用途限定API。以下はPOレビュー前の設計案。

個別APIの監査・冪等性の実装前補足案は[商品マスタの個別更新：監査・冪等性](PRODUCT_MUTATION_RECORDS.md)（未承認の設計詳細は実装前に確認）を参照。承認済みCSV設計は[別資料](PRODUCT_CSV_IMPORT.md)を正本とする。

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
| 01 | ProductApplicationService | Page<Product> search(ProductCode productCode, String productName, BrandId brandId, CategoryId categoryId, ProductStatus status, Pageable pageable) | 共通商品検索、SKU内包、原価非公開 |
| 02 | 同上 | Product lookup(ProductId productId) | 単一商品、SKU内包、原価非公開 |
| 03 | 同上 | Product register(Product product, IdempotencyKey idempotencyKey) | 初期SKU1件以上、一意コード/JAN/分類、原子的作成 |
| 04 | 同上 | Product update(Product product, long expectedVersion, IdempotencyKey idempotencyKey) | 商品許可属性、参照整合、集約版 |
| 05 | 同上 | Sku updateSku(ProductId productId, Sku sku, long expectedSkuVersion, IdempotencyKey idempotencyKey) | SKU許可属性、税分類、標準価格、ポイント制約、集約版 |
| 06 | 同上 | Sku addSku(ProductId productId, Sku sku, IdempotencyKey idempotencyKey) | 親商品状態・SKU一意性、集約ロック |
| 07 | 同上 | Sku lookupSku(ProductId productId, SkuId skuId) | 親所属・単一SKU版確認。在庫M2MはSKU登録時の存在/所属確認専用 |
| 08 | 同上 | void retireSku(ProductId productId, SkuId skuId, long expectedSkuVersion, IdempotencyKey idempotencyKey) | 最終有効SKUを除去しない、論理廃止 |
| 09 | 同上 | void retire(ProductId productId, long expectedVersion, IdempotencyKey idempotencyKey) | 商品と所属SKUの原子的論理廃止、不可逆 |
| 10 | BrandApplicationService | Page<Brand> search(BrandCode brandCode, String brandName, MasterStatus status, Pageable pageable) | ブランド検索、頁 |
| 11 | 同上 | Brand lookup(BrandId brandId) | 単一ブランド照会 |
| 12 | 同上 | Brand register(Brand brand, IdempotencyKey idempotencyKey) | ブランド一意コード登録 |
| 13 | 同上 | Brand update(Brand brand, long expectedVersion, IdempotencyKey idempotencyKey) | ブランド許可属性・版更新 |
| 14 | 同上 | void retire(BrandId brandId, long expectedVersion, IdempotencyKey idempotencyKey) | 稼働中商品が参照するブランド廃止拒否 |
| 15 | ProductCategoryApplicationService | Page<ProductCategory> search(CategoryCode categoryCode, String categoryName, CategoryId parentCategoryId, MasterStatus status, Pageable pageable) | 共通分類検索、頁 |
| 16 | 同上 | ProductCategory lookup(CategoryId categoryId) | 単一分類照会 |
| 17 | 同上 | ProductCategory register(ProductCategory productCategory, IdempotencyKey idempotencyKey) | 分類登録、親子関係確認 |
| 18 | 同上 | ProductCategory update(ProductCategory productCategory, long expectedVersion, IdempotencyKey idempotencyKey) | 分類更新、親子循環・消滅参照拒否 |
| 19 | 同上 | void retire(CategoryId categoryId, long expectedVersion, IdempotencyKey idempotencyKey) | 現行商品/子が参照する分類は廃止不可 |
| 20 | TaxApplicationService | Page<TaxClassification> searchClassifications(TaxClassificationCode taxClassificationCode, MasterStatus status, Pageable pageable) | 税分類検索、頁 |
| 21 | 同上 | TaxClassification lookupClassification(TaxClassificationId taxClassificationId) | 単一税分類照会 |
| 22 | 同上 | TaxClassification registerClassification(TaxClassification taxClassification, IdempotencyKey idempotencyKey) | 独立税分類登録 |
| 23 | 同上 | TaxClassification updateClassification(TaxClassification taxClassification, long expectedVersion, IdempotencyKey idempotencyKey) | 税分類許可属性・版更新 |
| 24 | 同上 | void retireClassification(TaxClassificationId taxClassificationId, long expectedVersion, IdempotencyKey idempotencyKey) | SKU参照中は廃止不可 |
| 25 | 同上 | Page<TaxRate> searchRates(TaxClassificationId taxClassificationId, SalesForm salesForm, LocalDate effectiveOn, Pageable pageable) | 分類・販売形態・適用日で有効版検索 |
| 26 | 同上 | TaxRate lookupRate(TaxRateId taxRateId) | 単一税率版照会 |
| 27 | 同上 | TaxRate registerRate(TaxRate taxRate, IdempotencyKey idempotencyKey) | 改定版登録、期間境界・非重複 |
| 28 | 同上 | TaxRate updateFutureRate(TaxRate taxRate, long expectedVersion, IdempotencyKey idempotencyKey) | 未来版のみ変更、過去版不変 |
| 29 | SkuCostApplicationService | Page<SkuCost> search(SkuId skuId, Instant effectiveAt, Pageable pageable) | 原価管理権限・原価版検索 |
| 30 | 同上 | SkuCost lookup(SkuCostId skuCostId) | 原価管理権限・単一版照会 |
| 31 | 同上 | List<SkuCost> lookupEffectiveCosts(List<SkuId> skuIds, Instant shipmentOccurredAt) | 基幹M2M限定、SKU集合＋出荷時点の厳格照会 |
| 32 | 同上 | SkuCost register(SkuCost skuCost, IdempotencyKey idempotencyKey) | 税抜整数円、期間重複拒否 |
| 33 | 同上 | SkuCost updateFuture(SkuCost skuCost, long expectedVersion, IdempotencyKey idempotencyKey) | 将来版のみ、採用済み版不変 |

### SKUのDomain対応とHTTP表現（#250）

SKUレスポンスは `Sku` の全業務属性を返し、単体・Product内の埋込みとも所属 `productId` を必須とする。既存の `standardPriceYen` / `standardPriceType` は Domain `StandardPrice(yen,type)` と同じ `standardPrice` オブジェクトに統一。商品登録時の初期SKUと子SKU追加にもこのVOを使用し、ID・親商品ID・状態・版・時刻はサーバー確定のため入力に含めない。子SKUのMerge Patchでは `standardPrice` の `yen/type` を省略時は保持し、明示的null・空オブジェクトは禁止。許可された子属性だけを現Domain候補に反映し、既存のBean Validation・所属・版・親ロック・冪等性を維持。`jan/color/size` の明示nullは従来どおり。Product自体のPATCHでSKUを一括置換しない。

この契約は未実装のHTTP表現のみ。SKU原価の秘匿・用途別権限、実DBの価格2列、CSV標準列・論理レプリケーションは変更しない。EC管理BFF・在庫SKU所属照会等の後続利用側は承認後の新契約で実装する。

Product登録のHTTP bodyにクライアント由来ID/版/監査時刻を含めない。Controllerは登録候補からDomain生成に必要な値へmappingし、サーバーがID/時刻を割当（Domain invariantを守る）。同様に他Aggregateでサーバー管理の項目はAPI inputに持たせない。PATCHはapplication/merge-patch+json、商品SKU配列全体を置き換えるPATCHは不可。SKUの追加・変更・廃止はProductの子URIに対する操作として同じ集約ロックで排他。PATCH/DELETEのIf-Matchは対象SKU自身の版、Product.versionも更新。POST追加はproduct親のロック・状態確認と冪等キーで排他。参照変更と有効状態の再確認は同じ短いTX。原価APIにはProduct DTOや顧客向け情報を混在させない。ProductのGETでSKUを埋込み取得する。在庫基盤のSKU登録（#118）に限り、専用M2M権限 inventory.product.read を子SKUのGETに付与して productId/skuIdの存在と所属を確認する。原価・その他マスタ検索/変更は許可せず、在庫で保持するのはSKU IDのみ。SKUの子GETは、POSTのLocation解決・単一SKU管理時のETag取得のために提供する（独立のSKU集約/別の上位コレクションは作らない）。

## 3. HTTP API定義

役割はpathで分けず、用途別scope/roleと対象認可。#284 の [M2M 共通認証契約](ARCHITECTURE.md#m2m-共通認証契約284) に従い、既存 API 定義の操作権限と以下の主体ごとの検証を組み合わせる。

- スタッフ：staff Realm の EC 管理 BFF 専用 confidential client `admin` を使用し、`member-admin` を流用しない。Authorization Code + PKCE、既存 staff と同じ必須 MFA。商品 API の単一 audience `product-api`、署名済み `azp` の `admin`、`resource_access.product-api.roles` の対象操作 role を照合する。原価閲覧（UC29/30）は `product.cost.read`、原価登録・将来版更新（UC32/33）は `product.cost.write`。原価等の機微操作では現行権限と MFA の確認を Security Filter 内で完了し、確認不能なら拒否し、確認成功時のみ ApplicationService/業務 TX へ進める。Method Security による操作権限と業務上の対象認可も維持する。
- 基幹：`m2m` Realm の Client Credentials 専用 `core-product-cost`、単一 audience `product-internal`、署名済み azp/sub の登録組と完全一致 `core.cost.read` のみで UC31 の厳格一括照会を認可する。UC29/30 の通常閲覧や UC32/33 の変更、他の商品 API には使用不可。最大5分の短命 access token と緊急 allowlist 失効を用い、毎要求の introspection は行わない。
- 顧客 Realm、他 issuer/client/subject/audience、他用途の M2M、staff token の UC31 への転用、M2M token の staff 操作への転用、混合 audience を拒否する。既存の在庫 M2M の子SKU存在・所属確認（`inventory.product.read`）は変更せず、その具体的な client 設定は個別設計で確定する。商品・在庫・EC の複数 API 用 token 取得・保管は #63 の後続設計で扱う。実 Keycloak の正例と誤 claim、role/scope、期限、鍵 rotation、失効の負例を検証し、認可失敗時に原価を読み出さない。

文書一覧は各操作の[API定義書](api/product/README.md)。GETは0始まりpage/size、最大100、許可されたキーの安定sort（初期は業務コード＋ID、期間版は有効開始＋ID）。POSTは201/Location、PATCHは200/ETag、DELETEは204論理削除。409参照状態/重複/版競合、412 If-Match不一致、422入力・業務不変条件、401/403、依存障害503。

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

## 4. 物理ERD（#142制約改訂候補）

全表を `product_master` スキーマに配置し、物理名は複数形snake_case、Domainクラスは単数形。図はスキーマ名を省略している。公開7表はEC購読側の[物理ERD](EC_PHYSICAL_ERD.md)と同じ列名・型・PKとする。

```mermaid
erDiagram
  brands ||--o{ products : brand
  product_categories ||--o{ product_categories : parent
  product_categories ||--o{ products : classification
  products ||--|{ skus : contains
  tax_classifications ||--o{ skus : classifies
  tax_classifications ||--o{ tax_rates : rules
  skus ||--o{ sku_costs : private_history
  products {
    uuid id PK
    varchar(64) code UK
    varchar(200) name
    uuid brand_id FK
    uuid category_id FK
    varchar(16) status
    bigint version
    timestamptz updated_at
  }
  skus {
    uuid id PK
    uuid product_id FK
    varchar(64) code UK
    varchar(13) jan UK
    varchar(64) color
    varchar(64) size
    uuid tax_classification_id FK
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
    uuid parent_id FK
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
    uuid tax_classification_id FK
    varchar(16) sales_form
    integer rate_bps
    date effective_from
    date effective_to
    bigint version
    timestamptz updated_at
  }
  sku_costs {
    uuid id PK
    uuid sku_id FK
    bigint unit_cost_yen
    timestamptz effective_from
    timestamptz effective_to
    bigint version
    timestamptz updated_at
  }
  master_audits {
    uuid id PK
    varchar(32) resource_type
    uuid resource_id
    bigint version
    varchar(200) actor_ref
    varchar(32) action
    varchar(64) reason_code
    timestamptz occurred_at
  }
  idempotency_records {
    varchar(64) actor_scope_hash PK
    varchar(64) operation PK
    varchar(64) key_hash PK
    varchar(64) request_digest
    uuid result_id
    varchar(32) status
    timestamptz expires_at
  }
  replication_heartbeats {
    varchar(64) stream PK
    bigint watermark
    timestamptz published_at
  }
```

- 各リソースのUUID主キーと一意業務コード、冪等記録の複合主キー、heartbeatのstream主キーは非NULL、コード不変・廃止後再利用なし。SKU JANは任意、存在時は8/13桁数値とチェックディジット、部分UNIQUE（NULL複数可）。商品内バリエーション組（入力どおりの色/サイズを完全一致で比較し、NULL同士を同値として扱う）一意、初期SKU最低1、包含SKUは既存OpenAPI契約の1〜100件（廃止SKUも含む）。商品/SKU status ACTIVE/RETIRED、RETIREDの新規販売不可。稼働商品には最低1有効SKU、親廃止時は全SKUを同じTXで廃止する候補。品名/ブランド/分類必須（未分類はマスタの明示値）。ブランド・分類廃止時には現役参照をロック下で検索して409。分類親NULL=root、自己/循環をトランザクションで拒否（階層変更直列化）。
- 標準価格整数円、0〜9007199254740991、JPY・INCLUSIVE/EXCLUSIVE、EC採用初期値に過ぎない。ポイント契約上可否は両方非NULL・デフォルトは明示して登録、SKU.versionを公開版として使う。変更版を注文時snapshotに固定（ECがさらに絞れるが緩和不可）。親ProductのversionはSKU変更時も増加、SKU個別versionも増加。
- `tax_rates`: classification FK、sales_form enum DELIVERY/TAKEOUT/DINE_IN（デモはDELIVERYのみ実装）、rate_bps整数0〜10000、JST業務日[start,end)、end NULL可、期間重複禁止。旧適用版の率・開始を変更しない。新しい将来版の登録で直前OPEN期間を同一TXで閉じて合間/重複を防ぐ（他の未来版と重複なら409）。適用済み終了日の遡及変更禁止。税率選択の欠損はEC側販売停止、経過措置の取引時判定は#16。  
- `sku_costs`: sku FK、税抜JPY整数円0〜9007199254740991、UTC instant [from,to)、唯一の適用版。旧使用済み版の単価/開始を変更データとして認めない。将来改定は同じTXで直前OPENを閉じ新規版を登録、過去版は履歴。基幹はSKU+出荷確定時刻の版を固定。原価と税率の非重複制約は親ロック＋DB一意/チェック、必要ならPG exclusion制約を採用し実DB並行試験（拡張必須依存は理由を明記し独立レビュー）。
- 監査は追記のみ、操作主体/理由はSecurityContext・運用理由コード、原価値をログ/共通監査出力に載せない。冪等記録は入力ハッシュ/操作/キー、同じキー異なる入力409、結果本文を保存しない。外部データ不足/無効、版、重複は拒否。
- 索引候補：products(code,name,brand_id,category_id,status)、skus(product_id,code,jan,tax_classification_id,status)、product_categories(parent_id,status)、tax_rates(tax_classification_id,sales_form,effective_from)、sku_costs(sku_id,effective_from)、master_audits(resource_type,resource_id,occurred_at)。索引は実検索・EXPLAINで必要性を確認。FKは同一基盤のみ、ECや基幹に横断FKなし。

### 4.1 列型・入力制約の共通方針（#131/#132）

| 列/値 | 物理制約と既存API/Domainの意味 |
|---|---|
| 各業務code | VARCHAR(64)、必須1〜64文字、Unicode Cc不可、UNIQUE・不変。外部コード/JANと別 |
| products.name / その他マスタname | VARCHAR(200) / VARCHAR(100)、必須1〜上限文字、Unicode Cc不可 |
| skus.jan | VARCHAR(13) NULL可、非NULL時はASCII数字8桁または13桁＋チェックディジット。先頭0を保持 |
| skus.color / size | VARCHAR(64) NULL可、非NULL時は1〜64文字、Unicode Cc不可。入力値をそのまま保持し、商品内の組の一意性を完全一致（NULL同士は同値）で維持 |
| 公開各表のstatus / standard_price_type / sales_form | VARCHAR(16)＋CHECK（各既存enumの許可値のみ、必須） |
| 金額・率・版 | 金額bigint＋CHECK 0〜9007199254740991、税率integer＋CHECK 0〜10000、version bigint＋CHECK 0以上。金額を浮動小数や文字列にしない |
| ID・日付・時刻 | IDはuuid、税率の適用日はdate、原価の適用時刻・更新/監査/期限はtimestamptz。期間終了と分類の親IDは既存契約どおりNULL可 |
| master_audits | resource_type/action VARCHAR(32)、固定の内部資源/操作識別値のみ。actor_ref VARCHAR(200) は検証済みSecurityContextから得る非PIIの内部参照、raw tokenや任意外部文字列を保持しない。reason_code VARCHAR(64) はX-Reason-Codeの1〜64文字と一致 |
| idempotency_records | actor_scope_hash/key_hash/request_digest VARCHAR(64)＋小文字16進64桁CHECK（SHA-256の内部表現）。operation VARCHAR(64) は内部操作識別値、status VARCHAR(32) は定義済み内部状態のみ。生キー（HTTPでは16〜128文字）・生payloadは保存しない |
| replication_heartbeats | stream VARCHAR(64) は定義済みストリーム識別値、watermark bigint、published_at timestamptz |

既存OpenAPI 3.1の文字列長とPostgreSQL UTF-8のVARCHAR/char_lengthはUnicodeコードポイント数で合わせる。JavaのString.length()や一般的な@SizeのUTF-16コード単位数をそのまま当てない（補助文字を2文字として誤って拒否しない）。対象値には再利用可能なコードポイント長のBean Validation制約を使い、1〜上限のCHECK、NULL可否、必須の非空制約（既存の業務上非空白が必要な値は@NotBlank）、JANのASCII桁規則はそれぞれ独立して検証する。NUL・不正なUnicode（孤立サロゲート等）はDB投入前に拒否し、絵文字や結合文字は書記素数ではなくコードポイント数で数える。既存の正規化規則以外のtrim、大小文字変換、正規化、切り捨ては行わない。色/サイズは[PO承認 #50](https://github.com/netakiryosuke/retail-commerce-platform/issues/50#issuecomment-8248746239)（[確定内容](https://github.com/netakiryosuke/retail-commerce-platform/issues/50#issuecomment-8248758299)）に従い、個別API・Domainの構築/復元/更新・DB保存・将来の標準CSVで有効な入力値を無変換で保持し、暗黙のtrim、NFC等のUnicode正規化、大小文字・全半角変換を行わない。商品内の色/サイズ組は各値の文字列完全一致（各成分のNULL同士は同値）で重複とする。DBの `(product_id, color, size)` の一意制約も同じ比較意味にする（例：決定的な `C` 照合順序と `UNIQUE NULLS NOT DISTINCT`）。長さ・必須・不正Unicode等の検証は既存どおり。サーバー生成の内部識別値も上限内に収まる方式を実装時に確認し、未知値を切り捨てない。API path/JSON、HTTPステータス、既存の公開属性は変更しない。

[共通Cc制約のPO承認 #396](https://github.com/netakiryosuke/retail-commerce-platform/pull/396)（[詳細設計 #182](PRODUCT_TEXT_CONSTRAINTS_CC.md)）に従い、商品・ブランド・共通分類・税分類のcode/name、SKUのcode/color/sizeの11業務属性にUnicode General Category Cc（U+0000〜001F、U+007F〜009F）を含めない。先頭・途中・末尾を問わず拒否し、非NULL値の長さ・非空白、既存NULL可否、JANのASCII数字規則・完全一致比較を維持する。Cf・絵文字・結合文字等の有効値は変換しない。個別APIの入力/正常レスポンスと共通Domain制約を一致させ、業務入力違反は既存422の扱いとする。GETのcode/name検索条件、監査理由/主体・技術識別子は本制約の追加対象外。DBの追加CHECKは承認済み前方migration方針に従う後続実装であり、購読側のsource業務CHECK非複製方針は維持する。

### 4.2 Domainの構築・復元・更新

Product（包含するSkuを@Validで検証）、Brand、ProductCategory、TaxClassification、TaxRate、SkuCostおよび各Value Objectで、@NotNull/@NotBlank（業務上非空白の値）/@Pattern/数値制約等と上記コードポイント長制約を適用する。対象11業務属性は独立した共通Cc制約（@NoControlCharacters）も適用する。既存のnullable属性に必須制約を追加しない。共通DomainValidatorはValidatorFactory/Validatorを再利用し、Spring非依存で初期化済みフィールドを明示検証する。recordのcompact constructor内で暗黙代入前のthisを検証せず、明示canonical constructorで代入後に検証する等の方式を採る。直接生成、HTTP登録/更新、Repositoryからの復元、将来のCSV取込も同じ不変条件を通し、不変な新インスタンスの生成又は更新後検証で無効な状態を外部へ返さない。

商品/SKUの所属・参照有効性、稼働SKU件数、コード/JAN/バリエーション一意性、分類循環、期間開始/終了・非重複、廃止・過去版不変などは既存のDomain/集約/ロック/DB制約を維持する。Bean Validationのみで置換しない。Domain違反は既存422（状態・重複競合は409等）に安全に変換し、例外/ログ/エラーには拒否値・原価・actor参照・冪等キー等を露出させない。復元時の不正データは入力エラーと同一視せず、内部整合性障害として扱う。

## 5. PostgreSQL公開契約

publisherとEC subscriberは別DBで、両者の完全修飾名を `product_master.products`、`product_master.skus`、`product_master.brands`、`product_master.product_categories`、`product_master.tax_classifications`、`product_master.tax_rates`、`product_master.replication_heartbeats` に揃える。publicationはこの7表と図中の列だけを明示登録し、FOR ALL TABLES / 全schema公開を使用しない。将来の列追加も自動公開しない。公開列はjan/color/size/parent_id/effective_toのみNULL可、それ以外はNOT NULL。EC物理ERDの列名・型・PKは一致し、購読DDLでも同じNULL条件を採用する。6リソースはid、heartbeatはstreamを同じPKとして双方で用いる（REPLICA IDENTITY DEFAULT、PK列をpublicationに含める）。論理レプリケーションのINSERT/UPDATE/DELETE適用と初期snapshotを隔離試験で確認する（業務廃止の物理DELETEは追加しない）。原価 `sku_costs`、`master_audits`、`idempotency_records` は公開対象外。#129の未承認CSV用staging/監査等も将来公開対象へ含めない。商品コード、分類、ブランド、SKU/JAN、色サイズ、状態、標準価格（税区分）、税分類と税率版、SKU点制約/版、更新時刻とheartbeatのみ。専用発行/購読運用資格情報・別DB/別ロール、EC runtimeにレプリケーション権限とマスタ接続権を与えない。購読テーブルはEC runtime read-only、EC固有の販売情報と分ける。初回全テーブルready＋heartbeat確認、通常の許容遅延案10秒以内、60秒超/初期未完/必要版なし/同期障害時は新規販売・価格確定を止める（具体閾値は試験でPO確認）。既存成立注文の確定スナップショットを変更しない。DDLはsubscriber先行の段階変更、同一クラスタ内slot作成/初期コピーは実PGで試験。原価を公開する変更は本契約では許可しない。#53の受入として書込拒否、同期停止・再開・初期コピー、列情報漏洩/権限分離を検証。

## 6. 受入・依存

- #142の設計は先にPOレビュー。#50/#51/#53業務実装前にこの契約を確定し、既存業務表が未実装なら当該Issueへ制約を継承する。既存DBに適用する場合は既存値/参照と名前を検査し、切り捨てや適用済みmigration書換えをせず前方migration（publisher/subscriberの段階変更）で対応する。
- 直接生成/復元/更新、Unicode補助文字・結合文字の上限と上限+1、NULL可否/空、色/サイズの完全一致重複・NULL同値と暗黙変換なし（空白の有無・NFCの差・大小文字・全半角を区別）、JAN先頭0/桁/チェックディジット、価格/原価/税率/版の境界、DomainとDBの拒否一致、期間/参照/一意制約の並行検査を実施する。実PGで公開7表のschema/table/列型/PK/replica identity、初期コピーと更新・廃止、原価・監査・冪等の非公開、EC runtime書込拒否を検証する。
- #129のCSV設計候補は既存業務コード/名称/色サイズ長・JAN・金額上限・コードポイント長を共有する。バイト数によるファイル上限とは分離し、独自の長さや正規化/Domain生成経路を設けない。色/サイズに暗黙変換を加えず、入力文字列の完全一致とNULLの比較は個別API・Domain・DBに揃える。任意項目の空セル→NULLはCSV構文上の値解釈であり、文字列の無断補正ではない。CSV候補の制御文字拒否規則と包含SKU件数（廃止分を含む）の解釈は同じ個別API/Domain制約になるよう#129のPOレビューで確認し、CSV独自の業務制約を追加しない。CSV候補は別IssueでPOレビューし、既存個別APIへの変更や取込専用列・表の追加は本Issueに含めない。

- #50 Product/SKU/Brand/ProductCategory/原価版の集約・Domain不変条件/DB/実並行検査。
- #51 税分類/税率、改定境界・NULL/報告、重複拒否、過去版固定。
- #53 公開レプリケーション、#57 管理画面、#105 基幹原価API。
- #17ポイント制約、#19原価時点と公開契約承認、#116のPO設計レビュー完了を先行。基盤単独起動の#47は業務契約なしで別に進められる。
- 全APIの権限別認可、他ID/所属違い、認証なし・不正issuer/aud・EC原価アクセス拒否。POST重複、PATCH JSON Merge Patch・ETag、廃止の再送と参照競合、期間並行登録、実DB制約、Domain/Repository境界、公開レプリカと行レベルの非公開原価。日付跨ぎの版選択を実ケースで検証する。
