# 商品マスタ標準CSV一括取込 詳細設計候補

[Issue #129](https://github.com/netakiryosuke/retail-commerce-platform/issues/129) ／ [商品マスタ詳細設計](PRODUCT_API_ERD_USECASES.md) ／ [個別API](api/product/README.md)

## 1. 業務範囲・取込識別

管理BFFから本社・取組先商品とも**自社標準CSV v1**を使用する。商品/SKUの登録・更新のみ。個別APIは維持し、同じProduct集約・同じ業務制約を利用する。ブランド/分類/税分類を新規生成しない、廃止・削除・原価/原価版・EC価格/ささげ・在庫・税率版は対象外。原価は機微性と別権限・有効期間のため別取込を将来検討し、原価列を拒否する。

標準ファイルには社内で確定した不変商品コード・SKUコードを指定する。取組先固有の商品/SKU番号は自社コードと別の名前空間、JANも別の販売識別子であり、値が一致しても同一と扱わない。取組先固有ファイルは担当者が自社コードを割当/照合し v1 へ変換してから取込む。この版で汎用外部マッピング台帳や取組先マスタ、JANによる自動統合は作らない（将来、取組先識別子＋外部商品/SKUコード→自社不変IDの管理を別に追加）。既存のコードに対する自動upsertはしない。取組先が付けたコードをそのまま内部UUIDにしない。先方データをAIで変換する場合も確認を経てこの境界に入力し、AIからDB直書きはしない。

## 2. CSV v1

- UTF-8（BOMの有無許容）・カンマ・CRLF/LF、引用符はRFC 4180相当（カンマ/二重引用符を引用し内部二重引用符を2個、改行を含むフィールドも論理レコードとして扱う。ただし名称/コード等の商品制約で制御文字不可）。文字列として解析しExcelの数値変換をしない。初行は固定ヘッダ・列順、列追加/重複・不一致を拒否、空行は末尾改行以外不可。ZIP/Excel/Shift-JISは対象外。
- 初期上限 2 MiB（ファイルbytes）・1000 SKUデータレコード・1商品100SKU（既存も合算）、全項目長は既存APIと整合（Unicodeコードポイントで上限を統一する#131方針）。HTTP/BFF/アプリでサイズ制限、上限超過413、空・破損・不正ヘッダ422。ファイル名は業務入力として保存せず、サーバー側でテンプレートを生成。CSVは一つのSKUを1行で、同じ商品を複数行へ反復。
- `product_operation` と `sku_operation` は CREATE/UPDATE。CREATEは対象コード未登録のみ（廃止含め再利用不可）、UPDATEは既存ACTIVEのみ。新商品は全SKU CREATE。既存商品にSKU CREATEを混在させて追加可、UPDATE対象SKUは同一親所属、他商品への付替え不可。既存SKUをファイルから省略しても廃止しない。空欄は任意項目だけ明示null、必須属性の空欄はエラー。商品属性を省略して旧値維持という意味にしない（同一値なら実更新なし）。
- 全行で同じ product_code の product_operation/name/brand_code/category_code が完全に同一であること。sku_codeは全ファイル一意、JANの8/13桁・チェックディジット/JAN重複・色サイズ組を商品単位で検証。参照コードからACTIVEで存在する自社IDと版を解決し、同時変更を適用時に再確認。コードは文字列のまま先頭0を保持、勝手なtrim/大小文字の変更はしない（既存Domain正規化規則に従う）。

| CSV列 | 必須／書式 | 意味 |
|---|---|---|
| product_operation | CREATE / UPDATE | 商品登録か既存更新 |
| product_code | 1〜64文字 | 自社商品コード、不変 |
| product_name | 1〜200文字 | 共通商品名 |
| brand_code | 1〜64文字 | 既存ACTIVEブランド |
| category_code | 1〜64文字 | 既存ACTIVE共通商品分類 |
| sku_operation | CREATE / UPDATE | SKU追加または既存更新 |
| sku_code | 1〜64文字 | 自社SKUコード、不変 |
| jan | 任意・8/13桁 | チェックディジット、一意、空=null |
| color | 任意・1〜64文字 | 空=null、既存Domain規則 |
| size | 任意・1〜64文字 | 空=null、既存Domain規則 |
| tax_classification_code | 1〜64文字 | 既存ACTIVE税分類 |
| standard_price_yen | 整数10進・0〜9007199254740991 | JPY・指数/符号/小数/桁区切り不可 |
| standard_price_type | INCLUSIVE / EXCLUSIVE | 内税/外税 |
| point_earn_allowed | true / false | 共通付与可否 |
| point_redeem_allowed | true / false | 共通利用可否 |

[例ファイル](product-import-example-v1.csv)（架空データ、既存参照とUPDATE対象がDBに登録済みである前提）／[ヘッダのみテンプレート](product-import-template-v1.csv)。アップロード前のBFF確認や表計算ソフトでは文字列として表示、CSVの内容を数式として実行しない。エラーに原値やファイル内容を全文出さない。

## 3. ユースケースとApplicationService

```mermaid
flowchart LR
  A["商品マスタ担当／管理BFF"]
  subgraph P["商品マスタ"]
    subgraph B["ProductImportApplicationService"]
      U34(["UC34 CSVテンプレート取得"])
      U35(["UC35 CSV受領・検証・プレビュー"])
      U36(["UC36 取込状態/結果照会"])
      U37(["UC37 検証済ファイルの一括登録・更新確定"])
    end
  end
  A --> U34 & U35 & U36 & U37
```

| UC | ApplicationService メソッド | 意味 |
|---|---|---|
| 34 | ProductImportTemplate downloadTemplate(ProductImportTemplateVersion productImportTemplateVersion) | 固定v1 CSV取得 |
| 35 | ProductImport validate(ProductImportSource productImportSource, String reasonCode, IdempotencyKey idempotencyKey) | 入力検証と既存版・参照解決。商品は未変更 |
| 36 | ProductImport lookup(ProductImportId productImportId) | 自分の検証・適用結果、行別エラー、失効状態 |
| 37 | ProductImport apply(ProductImportId productImportId, long expectedProductImportVersion, String reasonCode, IdempotencyKey idempotencyKey) | 最新対象・参照版を再照合、全商品/SKUと取込結果を同一TXで確定 |

ファイルをApplicationServiceへ渡す際はSpringのMultipartFileをDomainに漏らさず、Application層のファイル入力抽象/Parser Portを使用。CSV解析はInfrastructure、ControllerはHTTP形式・DTO変換。ProductImportはプレビュー/確定/期限/結果の状態を持つ別集約、Productは既存集約のまま。Product/SKUを直接SQLで更新しない。個別サービスと同じドメインモデル/Repository/参照チェックを共有し、複数集約を1ローカルトランザクションで操作するApplicationServiceの調整処理とする。Controllerを内部呼び出ししない。共通依存/個別サービスの責務分離を崩さない。

## 4. 状態・トランザクション・冪等

```mermaid
stateDiagram-v2
  [*] --> INVALID: 構文正しいが業務検証NG
  [*] --> VALIDATED: 全行の検証OK
  VALIDATED --> APPLIED: 同一TXで全商品/SKU/監査確定
  VALIDATED --> STALE: 版/参照/一意情報不一致
  VALIDATED --> EXPIRED: 24時間経過
```

1. アップロードはファイル全体を上限内で解析し、SHA-256/ファイルサイズ、正規化された行、Product/Sku/参照の存在と版・CREATE時の未存在を検証して保存。既存の集約を組み立てて不変条件の候補検証。エラーは一行ごとに論理レコード番号（ヘッダ1、最初のデータ2）と列、非PIIの理由コード。INVALIDのまま適用不可、修正済みCSVで新規プレビューを作る。原本は保存しない。
2. プレビュー成功時の想定件数（新商品/更新商品/新SKU/更新SKU/変更なしSKU）と検証版を返す。更新商品は属性または配下SKUが実変更される既存商品を重複なしで数え、SKU結果は処理対象行ごとに計数。INVALIDは適用予定件数0と個別エラーを返す。適用は利用者が確認し明示的に行う。24時間有効、登録/更新競合や期限を超えたものは再アップロード/再検証。プレビュー後に他者の商品/SKU/参照版が変わったら勝手に上書きしない。ファイル全行を適用するので行選択や部分成功はなし。実デモの1000行ならローカルTXで実施し、巨大ファイル/非同期は将来。
3. 適用開始時に取込行、対象Product、参照を一貫した順序でロック・照合。既存版・SKU所属・状態・一意制約・未存在・参照コード/ID版、有効SKU最大数を再検証。不一致なら全体をSTALE/409、入力/業務矛盾は全体拒否。新規やSKU追加はDB一意制約を最終防御にし、デッドロック/タイムアウト/DB障害時は全体をrollback、状態が確定しない場合にSTALEと誤認しない。トランザクション結果が不明ならGETで正本確認。同一TXで商品/SKU/監査・APPLIED/結果を確定するためAPPLIEDなのに商品が未反映、またその逆を許さない。商品とSKUの版を個別APIと同じ意味で増加（変更なしなら不要）。競合例外で業務変更rollback後、別TXで再度取込行をロックして結果が未成立と確認できた場合のみSTALE等を記録する。DB障害なら503、同じキーで再試行。正しい再試行で二重登録しない。
4. Idempotency-Keyは主体/操作スコープで、uploadはテンプレ版・ファイルのSHA-256・理由を、applyはimportId/版/理由を入力digestに含める。同じキー・同じ入力は同一import結果、不同は409。確定時に既存APPLIEDは再実行しない。同一ファイルの別キー/別importは別プレビューしCREATE競合/最新版を再検証。失効・確定した古いimportIdを再適用しない。状態・監査は90日（デモ案・運用設定）保持、期限後は410/404。生データのない監査目的のID・版・ハッシュ・件数・理由を保持する。

## 5. DB/ERD（新規物理表、既存Product/SKUは変更なし）

```mermaid
erDiagram
  product_imports ||--o{ product_import_rows : stages
  product_imports ||--o{ product_import_errors : records
  product_imports {
    uuid product_import_id PK
    varchar(200) actor_reference
    varchar(16) template_version
    varchar(64) file_sha256
    bigint file_byte_size
    varchar(32) state
    integer row_count
    integer error_count
    integer created_product_count
    integer updated_product_count
    integer created_sku_count
    integer updated_sku_count
    integer unchanged_sku_count
    varchar(64) upload_reason_code
    varchar(64) apply_reason_code
    timestamptz created_at
    timestamptz expires_at
    timestamptz applied_at
    bigint version
  }
  product_import_rows {
    uuid product_import_id PK,FK
    integer row_number PK
    varchar(64) product_code
    varchar(64) sku_code
    varchar(16) product_operation
    varchar(16) sku_operation
    jsonb validated_product_and_sku
    uuid product_id
    bigint expected_product_version
    uuid sku_id
    bigint expected_sku_version
    jsonb validated_reference_ids_and_versions
  }
  product_import_errors {
    uuid product_import_id PK,FK
    integer row_number PK
    varchar(64) column_name PK
    varchar(64) error_code PK
  }
```

- rowsのJSONはv1固定schemaで既存APIの上限・型/列許可・DomainValidatorを適用。任意長の生CSV・クレデンシャル・原価を保存しない。CREATE時は対象ID/version NULL＝未存在の期待値、UPDATE時は両方必須。JSON参照はbrand/category/taxClassificationのID+版。row_number>=2、固定csv順序。errorsはファイル単位row_number=1を使い、最大1行1代表エラーを返す（原因を修正して再検証）。一括取込の専用テーブルも既存商品公開publicationには含めない。
- APPLIED/STALE/INVALID確定または期限到来時にstaging rowsを消去。INVALIDは最初から正規化値を永続化しない。エラーコード・集計だけ保持。定期削除は既存運用タイマーまたはTTL処理の一つで行い、期限切れは適用時にも判定して古いステージを利用不可にする。状態のような限られた文字列はVARCHAR(n)+CHECK、マスタ物理命名・Domain値制約は#131/132の方針に従う。冪等記録は基盤の既存機構を利用し同じ保持期間と整合。
- 権限：staff realm product-api、`product.import` AND `product.write` をupload/applyに要求、テンプレートと本人結果は `product.import` 。更新対象権限、理由、actor監査を個別API同様に検証。一般商品閲覧者/顧客/M2M・他担当者のプレビューは拒否。権限を喪失した主体の過去IDからの適用も拒否。原価・個人情報は返さない。

## 6. API・受入・実装分割候補

[API一覧](api/product/README.md) ／ [OpenAPI](api/product.openapi.json)

- #50/#51のProduct/SKU/参照マスタ完成前に取込業務実装しない。#57のスタッフ管理BFFを利用。詳細設計のPOレビュー承認後に、A: Parser・取込ApplicationService/DB/4API、B: BFF画面/テンプレート/アップロード/検証結果/確定、C: 実DB/競合/権限/API E2E（A/B依存）を別Issueへ。
- 受入：複数SKUの新規・既存更新・追加正常、JAN先頭0/不正チェックディジット、同一SKU/商品属性不一致、他商品へのSKU付替え、参照廃止・価格超過、空欄nullable/必須、BOM/CRLF/引用符/不正UTF8、上限/原価列/CSV数式入力、他担当者/権限喪失、プレビュー後の同時更新・新規コード競合、全件rollbackと監査、再送/DB commit応答喪失/期限、結果の行番号、replicationに新しい非公開テーブルを含めない。
