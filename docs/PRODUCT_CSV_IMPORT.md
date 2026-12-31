# 商品マスタ標準CSV一括取込 詳細設計

[Issue #129](https://github.com/netakiryosuke/retail-commerce-platform/issues/129) ／ [商品マスタ詳細設計](PRODUCT_API_ERD_USECASES.md) ／ [個別API](api/product/README.md)

**PO合意済み（設計のみ、実装未開始）**：#142 / #152 がマージされた商品マスタ契約（[現行詳細設計](PRODUCT_API_ERD_USECASES.md)）に合わせた #129 専用設計。[PR #176の確認依頼](https://github.com/netakiryosuke/retail-commerce-platform/pull/176#discussion_r5107694054) に対する [POレビュー](https://github.com/netakiryosuke/retail-commerce-platform/pull/176#pullrequestreview-6572375609) により§7の採用方針とUC/ApplicationServiceの修正を確定する。個別登録・更新 API、既存商品マスタの実装Issue #50 / #51 / #53 は独立して進められる。追加の共通文字制約は個別契約と一体の別Issueで調整し、既存#50を止めない。実装は設計PRの統合・レビューゲート後に分割Issueで行う。

## 1. 業務範囲・取込識別

管理BFFから本社・取組先商品とも**自社標準CSV v1**を使用する。商品/SKUの登録・更新のみ。個別APIは維持し、同じProduct集約・同じ業務制約を利用する。ブランド/分類/税分類を新規生成しない、廃止・削除・原価/原価版・EC価格/ささげ・在庫・税率版は対象外。原価は機微性と別権限・有効期間のため別取込を将来検討し、原価列を拒否する。

標準ファイルには社内で確定した不変商品コード・SKUコードを指定する。取組先固有の商品/SKU番号は自社コードと別の名前空間、JANも別の販売識別子であり、値が一致しても同一と扱わない。取組先固有ファイルは担当者が自社コードを割当/照合し v1 へ変換してから取込む。この版で汎用外部マッピング台帳や取組先マスタ、JANによる自動統合は作らない（将来、取組先識別子＋外部商品/SKUコード→自社不変IDの管理を別に追加）。既存のコードに対する自動upsertはしない。取組先が付けたコードをそのまま内部UUIDにしない。先方データをAIで変換する場合も確認を経てこの境界に入力し、AIからDB直書きはしない。

## 2. CSV v1

- UTF-8（BOMの有無許容）・カンマ・CRLF/LF、引用符はRFC 4180相当（カンマ/二重引用符を引用し内部二重引用符を2個、改行を含む引用フィールドも論理レコードとして解析する。レコード区切りのCR/LFとセル内の文字を区別し、業務値は後述の共通Domain制約で判定する）。文字列として解析しExcelの数値変換をしない。初行は固定ヘッダ・列順、列追加/重複・不一致を拒否、空行は末尾改行以外不可。ZIP/Excel/Shift-JISは対象外。
- 初期上限 2 MiB（ファイルbytes）・1000 SKUデータレコード（ヘッダを除く）・1商品最大100SKU（既存のACTIVE/RETIREDを含む全SKU＋今回新規追加、更新SKUは重複加算しない）、全項目長は既存API/DBと同じUnicodeコードポイント上限。HTTP/BFF/アプリでサイズ制限、上限超過413、空（データ0行）・破損・不正UTF-8・不正ヘッダ422、非対応メディア415。ファイル名は業務入力として保存せず、サーバー側でテンプレートを生成。CSVは一つのSKUを1行で、同じ商品を複数行へ反復。
- `product_operation` と `sku_operation` は CREATE/UPDATE。CREATEは対象コード未登録のみ（廃止含め再利用不可）、UPDATEは既存ACTIVEのみ。新商品は全SKU CREATE。既存商品にSKU CREATEを混在させて追加可、UPDATE対象SKUは同一親所属、他商品への付替え不可。既存SKUをファイルから省略しても廃止しない。空欄は任意項目だけ明示null、必須属性の空欄はエラー。任意項目の空セル→nullはCSV構文上の値解釈であり、空白文字を含むセルをtrimして空欄に変換しない。商品属性を省略して旧値維持という意味にしない（同一値なら実更新なし）。
- 全行で同じ product_code の product_operation/name/brand_code/category_code が完全に同一であること。sku_codeは全ファイル一意、JANの8/13桁・チェックディジット/JAN重複・色サイズ組を商品単位で検証。参照コードからACTIVEで存在する自社IDと版を解決し、同時変更を適用時に再確認。コードは文字列のまま先頭0を保持、勝手なtrim/大小文字の変更はしない（既存Domain正規化規則に従う）。
- **共通制約（#152）**：`VARCHAR(64)` の商品/SKU/参照コード、`VARCHAR(200)` の商品名、`VARCHAR(64)` の色/サイズ（NULL可）、`VARCHAR(13)` のJAN（ASCII数字8/13桁）を既存Domain・OpenAPI・PostgreSQL `char_length` と一致させる。Unicodeコードポイント数を用いる（補助文字1、結合文字は別個、UTF-16単位数やUTF-8 bytesではない）。必須文字列の既存非空白制約、NULL可否、JANチェックディジット、金額上限、状態・参照・集約制約はDomainValidatorと集約の明示検証を通す。復元も同一検証、切捨て/独自のUnicode正規化なし。NULおよび不正Unicode（孤立サロゲートなど）は拒否する。**共通制御文字の追加拒否方針（PO合意）**：業務文字列のUnicode General Category Cc（U+0000〜001F、007F〜009F）はCSV・個別API・直接Domain構築/復元で同じく拒否する方針（改行・TABもセル値として不可）。ファイル構文のCR/LF、引用符やファイル先頭BOMは業務値ではない。絵文字/結合文字/Cfを一律拒否しない。#50の承認済み個別契約は本設計では変更しない。NUL/不正Unicode以外の新たな共通拒否範囲は個別契約と一体の別Issueで調整してから適用し、CSVだけの独自業務規則にせず、#50の実装を止めない。
- 商品ごとに既存の未入力SKU（廃止済みも含む）を保持した完全なProduct集約を復元し、今回追加/更新する全SKUと合わせて判定する。商品内の入力どおりの色サイズ組（各値の完全一致、NULL同士は同値）・JAN一意、最少1有効SKU、合計100SKU以下は個別APIと同じ。99既存（例：ACTIVE 1・RETIRED 98）+新規1は上限内、+2は拒否。100既存の既存SKU更新は件数違反としない。色/サイズは[PO承認 #50](https://github.com/netakiryosuke/retail-commerce-platform/issues/50#issuecomment-8248746239)（[確定内容](https://github.com/netakiryosuke/retail-commerce-platform/issues/50#issuecomment-8248758299)）に従い、個別API・Domain・DBと同じく有効な入力値をそのまま保持し、暗黙のtrim、NFC等のUnicode正規化、大小文字・全半角変換なし。完全一致の重複は拒否し、値が異なる組はこの制約上は別物として扱う。長さ・必須・不正Unicode等の既存検証は維持する。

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
| color | 任意・1〜64文字 | 空セル=null、それ以外は入力値のまま（完全一致） |
| size | 任意・1〜64文字 | 空セル=null、それ以外は入力値のまま（完全一致） |
| tax_classification_code | 1〜64文字 | 既存ACTIVE税分類 |
| standard_price_yen | 整数10進・0〜9007199254740991 | JPY・指数/符号/小数/桁区切り不可 |
| standard_price_type | INCLUSIVE / EXCLUSIVE | 内税/外税 |
| point_earn_allowed | true / false | 共通付与可否 |
| point_redeem_allowed | true / false | 共通利用可否 |

[例ファイル](product-import-example-v1.csv)（架空データ、既存参照とUPDATE対象がDBに登録済みである前提）／[ヘッダのみテンプレート](product-import-template-v1.csv)。アップロード前のBFF確認や表計算ソフトでは文字列として表示、CSVの内容を数式として実行しない。符号等で始まる商品名などを一律業務エラーにせず、テキストとして安全に表示する（出力時の数式実行対策。入力の値を勝手に書換えない）。エラーに原値やファイル内容を全文出さない。

## 3. ユースケースとApplicationService

```mermaid
flowchart LR
  A["商品マスタ担当／管理BFF"]
  subgraph P["商品マスタ"]
    subgraph B["ProductImportApplicationService"]
      U34(["UC34 CSVテンプレート取得"])
      U35(["UC35 CSV受領"])
      U36(["UC36 取込状態/結果照会"])
      U37(["UC37 商品一括取込"])
    end
  end
  A --> U34 & U35 & U36 & U37
```

| UC | ApplicationService メソッド | 意味 |
|---|---|---|
| 34 | ProductImportTemplate downloadTemplate(ProductImportTemplateVersion productImportTemplateVersion) | 固定v1 CSV取得 |
| 35 | ProductImport receive(InputStream csv, String reasonCode, IdempotencyKey idempotencyKey) | CSV受領の内部処理として解析・仮検証・既存版/参照解決、プレビュー作成。商品は未変更 |
| 36 | ProductImport lookup(ProductImportId productImportId) | 自分の検証・適用結果、行別エラー、失効状態 |
| 37 | ProductImport importProducts(ProductImportId productImportId, long expectedProductImportVersion, String reasonCode, IdempotencyKey idempotencyKey) | 利用者確認済みの一括取込。最新対象・参照版を再照合・再検証、全商品/SKUと取込結果を同一TXで確定 |

POSTはUC35の受領、PATCHはUC37の一括取込。検証は独立UCではなく受領および一括取込の内部処理であり、プレビューは受領の結果として返す。一括取込のJavaメソッド名は予約語 `import` を避け `importProducts` とする。

- ControllerはHTTP/multipart形式・DTOの変換を担当し、`MultipartFile#getInputStream()` で開いた `InputStream` を同期的に `receive` に渡す。Controllerがストリームの所有者としてtry-with-resources等で成功/失敗ともに閉じ、ApplicationService/Parserは受領呼出中にのみ消費して保持・非同期化しない。単一CSVなので独自の `ProductImportSource` 抽象は設けない。Spring型はApplicationService/Domainに漏らさない。
- ApplicationServiceはApplication層のParser Portを通してInfrastructureでCSV構文を解析・型付けし、読み込み中の実バイト数を制限する（2MiBを超えたことが分かる最初の1byteで中断して413、申告Content-Length等だけを信用しない）。上限内でファイルのSHA-256/実サイズを確定し、全行の型付き値を得る。Domain/DBに生ファイル・ストリームを渡さず、原本を保持しない。
- `ProductImportDomainService` は解析・型付け済みの複数行と既存Product集約/参照情報を入力として、行間・複数集約の業務制約を検証する（商品内・商品間のコード/JAN一意性、商品属性の整合等）。CSV形式解析やファイルI/O、トランザクション、Repositoryの取得/保存は担わない。個別Product/Skuの不変条件は既存Domainと共通にし、DomainServiceに複製しない。ApplicationServiceがRepository取得・DomainService呼出・結果返却/保存を調整する。受領でProduct/Skuの永続変更は行わない。
- `importProducts` は受領時の解析・型付きstaging値を復元し、最新の完全Product集約・参照コード/ID/版をロック下で再取得/照合、DomainServiceおよび既存Domain不変条件で再検証してから既存Product Repositoryで保存する。全商品/Sku、監査、取込結果・冪等記録の確定は1ローカルTX（詳細§4）。ProductImportはプレビュー/確定/期限/結果の状態を持つ別集約、Productは既存集約のまま。Product/Skuを直接SQLで更新せず、Controllerを内部呼出ししない。共通依存/個別サービスの責務分離を崩さない。

## 4. 状態・トランザクション・冪等

```mermaid
stateDiagram-v2
  [*] --> INVALID: 構文正しいが業務検証NG
  [*] --> VALIDATED: 全行の検証OK
  VALIDATED --> APPLIED: 同一TXで全商品/SKU/監査確定
  VALIDATED --> STALE: 版/参照/一意情報不一致
  VALIDATED --> EXPIRED: 24時間経過
```

1. CSV受領（UC35）は読み込み中に2MiB上限を検証し、ファイル全体を上限内で解析して、SHA-256/ファイルサイズ、CSV構文を解析し型付けした行（列ごとの文字列・数値・真偽値・NULLを解釈。入力文字列を勝手に正規化する意味ではない）、Product/Sku/参照の存在と版・CREATE時の未存在を検証して保存。既存の集約を組み立て、型付き行とともにDomainServiceおよび既存Domainで不変条件を仮検証。エラーは一行ごとに論理レコード番号（ヘッダ1、最初のデータ2）と列、非PIIの理由コード。INVALIDのまま適用不可、修正済みCSVで新規プレビューを作る。原本は保存しない。
2. プレビュー成功時の想定件数（新商品/更新商品/新SKU/更新SKU/変更なしSKU）と検証版を返す。更新商品は属性または配下SKUが実変更される既存商品を重複なしで数え、SKU結果は処理対象行ごとに計数。INVALIDは適用予定件数0と個別エラーを返す。適用は利用者が確認し明示的に行う。24時間有効、登録/更新競合や期限を超えたものは再アップロード/再検証。プレビュー後に他者の商品/SKU/参照版が変わったら勝手に上書きしない。ファイル全行を適用するので行選択や部分成功はなし。実デモの1000行ならローカルTXで実施し、巨大ファイル/非同期は将来。
3. 一括取込（UC37）開始時に型付きstaging行を復元し、取込行、対象Product、参照を一貫した順序でロック・照合。既存版・SKU所属・状態・一意制約・未存在・参照コード/ID版、ACTIVE/RETIREDを含む全SKUの最大数と有効SKU最少数をDomainServiceおよび既存Domainで再検証して既存Product Repositoryで保存。不一致なら全体をSTALE/409、入力/業務矛盾は全体拒否。新規やSKU追加はDB一意制約を最終防御にし、デッドロック/タイムアウト/DB障害時は全体をrollback、状態が確定しない場合にSTALEと誤認しない。トランザクション結果が不明ならGETで正本確認。同一TXで商品/SKU/監査・APPLIED/結果を確定するためAPPLIEDなのに商品が未反映、またその逆を許さない。商品とSKUの版を個別APIと同じ意味で増加（変更なしなら不要）。競合例外で業務変更rollback後、別TXで再度取込行をロックして結果が未成立と確認できた場合のみSTALE等を記録する。DB障害なら503、同じキーで再試行。正しい再試行で二重登録しない。
4. Idempotency-Keyは主体/操作スコープで（既存 `idempotency_records` の actor_scope_hash/key_hash/request_digest を利用し、生キーやpayloadは保存しない）、uploadはテンプレ版・ファイルのSHA-256・理由を、applyはimportId/版/理由を入力digestに含める。現在の本人認可・操作権限を確認後、同じキー・同じ入力は同じimportIdの現在の結果とETagを返す（uploadは201/Location、apply成功再送は200。古いIf-Matchでも同じ成功済み操作は再実行せず200。レスポンス本文の保存は不要）。違う入力は409、別キーでAPPLIEDを再確定する要求は409（If-Matchが古ければ412）、期限超過したVALIDATEDは410。同一キーでDB障害後に再試行する場合は確定/未確定を永続記録から判定。冪等記録とimportId/状態/結果の永続化は対応する作成・確定TX内。同一ファイルの別キー/別importは別プレビューしCREATE競合/最新版を再検証。失効・確定した古いimportIdを再適用しない。状態・取込結果・対応冪等記録はプレビューのcreated_atから90日（デモ案・運用設定）保持し、その間、期限切れVALIDATEDはEXPIREDとしてGET 200・適用410、削除後はGET/PATCH 404。APPLIED/STALE/INVALIDをEXPIREDに上書きしない。保持期限後の同一キーは新規リクエストとして扱われ得るので再送保証は保持期間内。一般の商品監査は既存監査の保持方針を変更しない。生データのない監査目的のID・版・ハッシュ・件数・理由を保持する。

## 5. DB/ERD（新規物理表、既存Product/SKUは変更なし）

```mermaid
erDiagram
  product_imports ||--o{ product_import_rows : stages
  product_imports ||--o{ product_import_errors : records
  product_imports {
    uuid product_import_id PK
    varchar(200) actor_ref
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

- `product_imports` はUUID PK（#155の共通契約による新規単独PK原則v7、wireは小文字ハイフン付き36字）、全列NOT NULL（apply_reason_code/applied_atはAPPLIED以外NULL）、template_version=v1、stateは定義済5値、SHA-256は小文字16進64桁、file_byte_size 1〜2097152、row_count 1〜1000、各件数0〜row_count、version>=0、expires_at=created_at+24h。actor_refは既存監査と同じ非PII内部参照で、理由コードは1〜64コードポイント。内部ID・ハッシュ・状態・理由を切り捨てず検証する。
- rowsのJSONはv1固定schema（商品名、参照コード/IDの対応、JAN/色/サイズ、標準価格円/税区分、ポイント付与・利用可否。参照版は別JSONにブランド/共通分類/税分類それぞれのIDとversionを固定構造で格納）で既存APIの上限・型/列許可・DomainValidatorを適用。任意長の生CSV・クレデンシャル・原価を保存しない。CREATE時は対象ID/version NULL＝未存在の期待値、UPDATE時は両方必須（非負版、商品とSKUで独立に判定）。その他のstaging列、全error列はNOT NULL。row_numberは2〜1001（論理レコード）、同一import内sku_code一意。商品属性のグループ整合性等は集約で検証し、行数/エラー数の上限をTXで保証。errorsは業務検証失敗の各データ行（2〜1001）に固定列名または `record`、原値を含めない固定理由コード、最大1行1代表エラーを返す（複合違反は該当行のうち最小論理番号/固定列順で代表エラー。原因を修正して再検証）。ヘッダ・ファイル形式不正は422/413/415のErrorで取込リソースを作成しない。一括取込の専用テーブルも既存商品公開publicationには含めない。
- APPLIED/STALE/INVALID確定または期限到来時にstaging rowsを消去。INVALIDは最初から解析・型付けした値を永続化しない。エラーコード・集計だけ保持。定期削除は既存運用タイマーまたはTTL処理の一つで行い、期限切れは lookup/apply 時にもClockで判定し、取込行ロックの下で VALIDATED→EXPIRED と版増加・staging消去を確定して返す（状態の見せかけ変更はしない）。状態のような限られた文字列はVARCHAR(n)+CHECK、マスタ物理命名・Domain値制約は#131/132の方針に従う。冪等記録は基盤の既存機構を利用し同じ保持期間と整合（result_idにimportIdを紐付ける設計、body保存不要）。子表は親の保持期限削除時に削除、商品テーブルへのstaging FKは不要（存在/版は適用時に検証）。状態・件数が矛盾するデータを復元時に内部障害として拒否する。
- 権限：staff realm product-api、`product.import` AND `product.write` をupload/applyに要求、テンプレートと本人結果は `product.import` 。更新対象権限、理由、actor監査を個別API同様に検証。一般商品閲覧者/顧客/M2M・他担当者のプレビューは拒否。権限を喪失した主体の過去IDからの適用も拒否。原価・個人情報は返さない。

## 6. API・受入・実装分割候補

[API一覧](api/product/README.md) ／ [OpenAPI](api/product.openapi.json)

- #50/#51のProduct/SKU/参照マスタ完成前に取込業務実装しない。#57のスタッフ管理BFFを利用。詳細設計のPOレビュー承認後に、A: Parser・取込ApplicationService/DB/4API、B: BFF画面/テンプレート/アップロード/検証結果/確定、C: 実DB/競合/権限/API E2E（A/B依存）を別Issueへ。
- 受入：複数SKUの新規・既存更新・追加正常、JAN先頭0/不正チェックディジット、同一SKU/商品属性不一致、他商品へのSKU付替え、参照廃止・価格超過、空欄nullable/必須、BOM/CRLF/引用符/不正UTF8・孤立サロゲート（直接Domain）・NUL、文字数上限の補助文字/結合文字/上限+1、共通制御文字拒否（個別契約と一体の別Issueで調整後、同じ範囲で個別API/Domain/CSVを試験）、2MiB・1000行と各超過、100SKU（廃止分含む）/101SKU・廃止SKUを省略した場合/並行追加、原価列/CSV数式入力の安全な表示、他担当者/権限喪失、プレビュー後の同時更新・新規コード競合、全件rollbackと監査、再送/DB commit応答喪失/期限、結果の行番号、replicationに新しい非公開テーブルを含めない。

## 7. POレビューで確定した点

以前の#129設計を維持し、既存#152の契約と矛盾するSKU数・文字数などを修正した。[確認依頼](https://github.com/netakiryosuke/retail-commerce-platform/pull/176#discussion_r5107694054) に対する [PO回答](https://github.com/netakiryosuke/retail-commerce-platform/pull/176#pullrequestreview-6572375609) に基づき、以下を採用する。

| 論点 | 採用方針（代替は不採用／将来） |
|---|---|
| 標準形式 | 1行1SKU、15列固定、CREATE/UPDATE明示、空欄＝null（任意のみ）。代替は別商品/SKUファイル・upsert。取組先固有形式の変換／外部コード自動照合は将来 |
| 更新・失敗 | 既存版の再照合・全件1TX、部分成功なし。代替は商品単位部分成功（再処理/監査の複雑さが増える） |
| 原価・権限 | 初期は原価除外・本人のみ・product.import AND product.writeで変更。閲覧の追加権限/他担当者の結果共有は必要が判明してから検討 |
| 容量・保存 | 2MiB/1000行、同期、24hプレビュー、90日結果/冪等、原本保存なし。運用負荷/デモ要件次第で調整 |
| 共通文字制約 | #152で確定済みのUnicode長・NUL/不正Unicode拒否は不変。追加のCc全拒否（TAB/CR/LF/C1を含む）を個別APIも含めた共通Domainルールとして採用する方針に合意。個別契約と一体の別Issueで調整してから適用し、#50のWIPや承認済み個別契約を本設計で変更・停止しない |

受入時には実PG/並行試験で個別APIと同じDomain制約・ロックを検証し、全商品/SKU変更、既存監査、取込結果・冪等記録の同時commit/rollbackを確認する。既存商品公開7表以外をレプリケーションに追加しない。設計PRでは静的整合性を確認し、Parser/BFF/実DBは実装Issueで試験する。
