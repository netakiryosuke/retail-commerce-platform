# 商品マスタ共通業務文字列の Unicode Cc 制約（#182 設計提案）

**PL（Dot）｜設計レビュー候補・実装未承認**  
根拠：[Issue #182](https://github.com/netakiryosuke/retail-commerce-platform/issues/182)、[CSV v1確定設計 §2/§7](PRODUCT_CSV_IMPORT.md)、[PO回答 #176](https://github.com/netakiryosuke/retail-commerce-platform/pull/176#pullrequestreview-6572375609)、[商品詳細設計](PRODUCT_API_ERD_USECASES.md)、[#50 完全一致の合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/50#issuecomment-8248746239)。調査対象ソースは `6d2a7ec6ac8c84cd772a85e87edb3cb187bd2318`。本書は共通制約の実装前レビューのための提案であり、既存API/ERD/Domain/DDLを変更しない。

## 1. 共通の受入条件

商品マスタの対象業務文字列に、Unicode General Category **Cc**（U+0000–U+001F、U+007F–U+009F、65コードポイント）を含む値は、位置・文字数・登録/更新経路にかかわらず拒否する。TAB/CR/LFやC1制御文字も値としては不可。ファイルの構文上のCRLF/LF、引用符、ファイル先頭BOMは業務文字列とは別に扱う。

維持するもの：

- 既存のUnicodeコードポイント長（1〜上限）、必須/NULL、必須文字列の非空白制約とNUL・不正Unicode拒否を緩和しない。
- 有効な値はそのまま保存・復元する。trim、NFC、大小文字・全半角変換、切捨て、Ccの除去/置換はしない。Cf、絵文字、合成文字/結合文字、空白文字を一律拒否しない（既存非空白/長さ制約は維持）。
- SKUの色/サイズはNULL同士のみ同値、その他は元入力の完全一致。任意セルの空文字→NULLはCSVの既存契約であり、空白を空セルに変換しない。JANは既存のASCII数字8/13桁・チェックディジット・先頭0・NULL契約を維持する。
- 既存の個別APIの操作、署名、権限、HTTPステータス、長さ、DB列/型/NULL、UUID、原価秘匿、集約/状態/一意制約は変えない。新たにCcを含む業務入力は既存の入力/Domain違反と同じ422、安全な列名・理由のみを返す。復元不正は内部整合性障害であり、顧客入力エラーに見せたり補正したりしない。

## 2. 対象列の棚卸し

現実装の `CodePointLengthValidator` はコードポイント数、NUL、孤立サロゲートを検証するが、NUL以外のCcは一律拒否していない。V2のmandatory nonblank CHECKは「非空白文字が少なくとも1個」であり、例えば通常文字にTABが混在する値はCc一律拒否の代替にならない。SKU任意色/サイズは非NULL時の長さのみを検査する。

| Domain / 物理表 | Cc追加拒否対象（新規11列） | 現行の長さ/NULL | CSV v1で対応する値 |
| --- | --- | --- | --- |
| Brand / `product_master.brands` | `code`, `name` | 64/100、両方必須非空白 | `brand_code`（既存参照、名称は取込対象外） |
| ProductCategory / `product_master.product_categories` | `code`, `name` | 64/100、両方必須非空白 | `category_code`（既存参照） |
| TaxClassification / `product_master.tax_classifications` | `code`, `name` | 64/100、両方必須非空白 | `tax_classification_code`（既存参照） |
| Product / `product_master.products` | `code`, `name` | 64/200、両方必須非空白 | `product_code`, `product_name` |
| Sku / `product_master.skus` | `code`, `color`, `size` | code64必須非空白、color/size64 NULL可・非NULLは1以上 | `sku_code`, `color`, `size` |
| Sku / `product_master.skus` | `jan`（既存規則確認のみ） | NULL可、非NULL ASCII数字8/13桁＋チェックディジット | `jan`（空セル=NULL） |

JANは既存のDomain `@Pattern` とV2 `skus_jan_valid` によりCcは許容されない想定。全境界の実DB/API/Domain試験で確認し、欠落が実証された場合のみ同じ既存ASCII規則の不整合として訂正を別途確認する。JANの新たな業務ルールや一意性変更はしない。

CSVの参照コードには同じ商品マスタのcode制約を適用し、未存在/廃止済み参照の業務検証より先に不正文字を拒否できるようにする。CREATE/UPDATE、価格型、boolean等の固定語/数値、UUID、状態、ハッシュ、冪等キー、運用heartbeat streamは今回の自由業務文字列ではない。監査 `master_audits.actor_ref`（信頼済み内部主体）・`reason_code` と取込用理由コードは現行の運用監査契約（V3およびCSV §5）に従う。これらを対象に追加することは本提案では決めない。

## 3. Domain・API・CSVの共通検証案

### Domain

- 独立した再利用可能な Jakarta Bean Validation 制約（名称候補 `NoControlCharacters`）を11業務属性に明示する。既存 `CodePointLength` と `@NotBlank` はそのまま保持し、長さの名前に業務拒否範囲を暗黙追加しない。制約の判定はUnicodeコードポイントごとに `Character.getType(codePoint) == Character.CONTROL`（または等価な明示範囲）を拒否する。nullは別の必須制約に任せる。NUL/孤立サロゲートは既存の妥当Unicode検証も引続き拒否する。
- 現在のBrand/ProductCategory/TaxClassification/Product/Skuの明示コンストラクタ内 `DomainValidator` を継続し、更新で形成する新EntityとRepository復元も同じ制約を通す。取得済み不正値を正常値として返さない。CSVの参照コード・型付き行が別の境界になる場合は同じ制約を使用し、専用の文字正規化/判定式を作らない。
- この制約は #50 のコード不変、SKUバリエーション完全一致、既存の状態・業務金額・集約不変条件とは独立である。

### 個別API

現行OpenAPI 3.1のリクエスト・正常レスポンスに同じ制約を記載する提案。具体的なcomponent対象：

| 業務種別 | schema |
| --- | --- |
| Brand | BrandCreate.code/name、BrandPatch.name、Brand.code/name |
| ProductCategory | ProductCategoryCreate.code/name、ProductCategoryPatch.name、ProductCategory.code/name |
| TaxClassification | TaxClassificationCreate.code/name、TaxClassificationPatch.name、TaxClassification.code/name |
| Product | ProductCreate.code/name、ProductPatch.name、Product.code/name |
| Sku | SkuCreate.code/color/size、SkuPatch.color/size、Sku.code/color/size（JANの既存patternは維持・確認） |

ネストされたProduct/SKUは既存参照先schemaを使用し二重定義しない。JSON Merge Patchの省略/明示null、色/サイズnull、必須属性の既存違いは変更しない。例としてOpenAPI/JSON Schemaでは `not` の中に `type: string` と未アンカーの禁止文字pattern（`[\\u0000-\\u001F\\u007F-\\u009F]`）を置く案。nullableの文字列枝/型を維持し、改行を含む値でも先頭/途中/末尾いずれも検出する実検証を行う。厳密な実装表現はSpectral/OAS検証と実リクエスト結果で確認する。個別 create/update/get/list Markdownも、対象属性の説明に同じ制約を明記する（スキーマ名や公開レスポンス項目は追加しない）。

検索条件のcode/nameは現行OASに存在するが、保存する業務値と検索文字列は区別される。本提案の対象は保存/復元/公開する業務属性であり、任意のGET検索条件の新たな422契約化はPO確認事項とする（対象：/products、/brands、/product-categories、/tax-classificationsのcode/name。現行検索実装・条件の意味を勝手に変更しない）。

### CSV v1・エラー

- #390の `ProductImportCsvReader` は生バイト、厳密UTF-8、BOM、固定15列、引用符、論理レコード、上限の構文境界。引用セル内CR/LFを論理行として正しく読み、Cc（NULを含む）やUnicode/空白は型付き業務値への変換まで保持する。Readerで先回り拒否/除去せず、#390の承認済み動作・例外cause秘匿を保つ。
- 型付き値を作る #183 の後続で、上表のcellに同じDomain制約を適用する。任意cellは空文字のときだけNULL。必須cellの空/非空白違反はこれまでの方針のまま。構文が正しいが業務文字列が不正なCSVは `INVALID` の代表エラー（ヘッダ1、最初のデータ2の論理行番号、固定列名/理由コード、原値なし）として扱う。UTF-8不正、壊れた引用、ヘッダ不一致等の構文不正は従来どおりリソースを作成しない。固定理由コード名/APIのエラー本文に追加情報を勝手に決めない。
- 取込前の参照/集約不変条件、受領/確定の再検証、#183のTX・冪等・保管期限/件数は本差分対象外。#182の共通制約が成立してから取込業務側へ接続する。

## 4. DB制約・既存値の影響確認案（実行未承認）

V2の既存CHECK/UNIQUE/NULL/照合/型は保持。最新適用済みmigrationはV5であるため、新規制約は**次の未使用Flyway版**（現時点V6候補）で追加する。V2、V3、V4、V5を編集しない。

- UTF-8 PostgreSQLではU+0000はtext/varcharに格納できない。非NUL Ccの64コードポイント（U+0001–001F、007F–009F）は、候補として `value COLLATE "C" !~ U&'[\0001-\001F\007F-\009F]'` のように明示範囲をCHECKする。locale依存の文字クラスのみやbyte単位の正則表現に依存せず、実PGで全コードポイントの受入/拒否一致を計測して表現を確定する。nullableは既存null可否を保つ明示条件とし、必須非空白CHECKや色サイズ一意性はそのまま。11列に適切な個別constraint名をつけ、旧制約を置換しない。
- 先に、**許可済み隔離PGまたは別途確認済み対象の読取専用調査**で11列の違反件数、対象テーブル別合計、ACTIVE/RETIRED別の影響数を数える。原文、ID一覧、コード、名称、資格情報を一般ログ/レビューに出さない。現時点ではスキーマソースの棚卸しのみで、既存実データを読んでいないため「違反0件」とは判断しない。
- 違反0件の確認だけで制約を安全とみなさない。導入するmigrationは既存のV4/V5と同じowner/schema/DB/role前提を検証し、同一TXの `ADD CONSTRAINT CHECK` で既存行も検査する案。事前確認後の並行書込もDB側で確実に拒否/検出する。違反行があればmigrationを失敗・全rollbackさせる。恒久的な NOT VALID、runtime ALTER権限、手動修正/切捨て/削除は追加しない。
- 実データ違反が検出された場合は停止し、POに対象件数・影響と別の修正方針を確認する。可変属性の利用者確認済み修正、不変codeの扱い/参照・既存スナップショット保全は区別する。既存コードの再採番/置換/統合、廃止行の削除、Cc除去による重複生成は一切自動化しない。廃止済み行も復元される設計のため、廃止状態にするだけでは新制約を満たしたことにしない。
- 新旧アプリとDBが不整合な期間を作らない運用を別途確認する。初期専用DBではmigration/アプリ切換えを同じデモ導入手順で確認する。既存利用中DBでは書込停止/切換え順序とロック時間、失敗時復旧指針を事前に合意する（本書は実DB接続・運用変更の承認ではない）。
- 対象11列は既存の公開商品レプリカ列でもあるが、購読側はsourceの業務CHECK/FKを複製しない承認済み方針（[EC replica migration](../services/ec/replica-migrations/README.md)）を維持する。publication列、EC runtime権限、購読DDL、過去注文snapshotを変更しない。隔離結合試験で新規Cc更新がpublisherで拒否され、許容値は無変換でreplicaに到来することを確認する。既存subscriber不正値が検出された場合の扱いはsourceデータ対処と同期整合の別判断とし、subscriberを直接修正しない。

## 5. 検証マトリクス・完了ゲート

| ケース | Domain/個別API | CSV v1 | PostgreSQL/復元 |
| --- | --- | --- | --- |
| 全Cc65、先頭/途中/末尾（U+0000、0009、000A、000D、001F、007F、0080、0085、009F等） | 11属性すべて拒否、既存必須/NULL維持。JANの既存ASCII規則も確認 | 構文有効なら該当cell・論理行のINVALID（NUL含む）。引用CR/LFも業務値として拒否 | NULは格納不能、残り64は各列のCHECK、INSERTと許可されたUPDATE経路双方で拒否。直接復元で不正値を成功扱いしない |
| 許容境界（埋込みU+0020、007E、00A0、Cfの200D/FEFF、補助漢字/絵文字、結合文字） | 既存上限/非空白/NULL内で保持 | 初回BOMは構文除去、セル内FEFFは保持。CRLF/LFレコード区切り正常 | 保存／復元／許可済みreplicaで完全一致 |
| 文字数64/100/200および+1、空/null、孤立サロゲート、JAN先頭0・桁・チェックディジット | 既存制約の回帰 | 任意の空cellだけnull。空白/有効Unicodeは無変換、不正UTF-8は従来構文拒否 | 既存VARCHAR/CHECK/一意/NULL/UTF-8規則の保持 |
| 色サイズの完全一致/NULL同値、NFC/NFD、大小/全半角・空白差 | 既存集約と同一 | 個別と同じ業務結果、勝手な文字変換なし | 既存 `COLLATE "C"`/UNIQUE NULLS NOT DISTINCT を保持 |
| 既存違反あり/なし・並行書込・owner境界 | 不正復元は内部整合性障害 | 型付け/業務入力エラーの秘匿 | 専用PGで旧V2〜V5の合法/違反試験行を入れ、前方migrationの成功/失敗ロールバックとowner/runtime権限を検証。違反既存行を自動変更しない |

追加の検証対象：現行 `BrandTest`、`ProductCategoryTest`、`TaxClassificationTest`、`ProductTest`、`SkuTest` と共通制約UT、`ProductImportCsvReaderTest` のraw構文回帰、後続型付け/Controllerの同一共通制約試験、`product_master_constraints.sql` に相当する隔離PG実測。OAS各schemaと個別API文書、ERD記載の同じ制約を照合する。原値が非公開であることも負例に含める。migration追加時のPOM検査対象登録は既存Harnessの実測指紋をPOに個別承認してから例外台帳へ追加する。この設計PRにはコード、POM、台帳、実データ操作はない。

## 6. PO確認事項

1. **対象範囲**：上表の11自由業務文字列と既存JAN規則の確認、CSV参照codeへの共通適用でよいか。GET code/name検索条件のCcも同時に拒否するかは別途判断したい。監査理由/主体や技術識別子への範囲拡張は今回は行わない案でよいか。
2. **共通制約の表現**：既存長さ制約は維持し、独立した共通Cc Bean Validation制約とOAS/DBの同じ禁止範囲を採用する案でよいか。
3. **既存値の扱い**：違反件数が0なら前方migrationを検証、違反があれば導入停止・PO修正方針の別承認とする。実データを勝手に補正/再採番/削除しない。既存環境の書込停止/切換えやsubscriber影響は実運用前に別途確認する。

PO設計レビューと独立レビューの後、共通Domain/API契約・前方DDL検証を小粒に実装し、#183の型付き受領へ接続する。
