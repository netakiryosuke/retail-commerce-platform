# 商品マスタ個別更新：監査・冪等記録の永続化詳細候補（#50）

[承認済み設計補足 #232](PRODUCT_MUTATION_RECORDS.md)／[API・ERD](PRODUCT_API_ERD_USECASES.md)／[CSV設計 #129](PRODUCT_CSV_IMPORT.md)。本書は**未承認の鍵版・DBロール移行・アダプタ詳細案**。業務API・DDL・ロール・設定はまだ変更しない。承認後、V3 migration/JDBC/実PG試験を先行し、書込UCは後続とする。

## 1. 現状と不足

- V1は `CREATE SCHEMA product_master AUTHORIZATION CURRENT_USER`、V2は商品の業務表6表を作成（brands/product_categories/tax_classifications/products/skus/sku_costs）。監査・冪等表は未実装。適用済V1/V2は変更しない。
- 現在の init.sql は `product_master_app` に DB CREATE、public schema CREATEを与え、Composeは同じロールでFlywayとアプリを動かす。schema/業務表と public.flyway_schema_history は既存app所有。このまま監査INSERT専用GRANTを追加しても、所有者のALTER/DELETE権限が残るため#232に不適合。
- 既存JDBCは同一業務TXを要求し、商品親/SKU・分類・原価順のロック、楽観版、PostgresTimestamp精度を持つ。本候補はそれを変更しない。既存の内部照会UC02/07は独立。
- 既存 smoke.sh はapp自身によるFlyway履歴照会、CREATE TABLE persistence_test_marker、データ検査を行う。ロール分離と同時に試験用markerの作成主体を所有者へ変え、必要な試験限定権限を付与する。実行時ロールのCREATE権限を試験目的で復活させない。

## 2. 物理ERDの追加1列（承認対象）

既存ERDの二表をV3で新規作成する。鍵版だけは明示的な追加列として承認を得る。個別APIとCSVが共有する表のため、全レコードへのHMAC強制やCSVのdigest変更は不可。

```mermaid
erDiagram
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
    varchar(64) digest_key_version
    uuid result_id
    varchar(32) status
    timestamptz expires_at
  }
```

- 全列NOT NULL、例外は `digest_key_version`（CSV専用、NULL）。提案は VARCHAR(64) COLLATE "C"、個別の非NULL値はASCIIの不変キー版識別子（例 v1/v2、許容 `^[A-Za-z0-9_-]{1,64}$`）。キーそのもの・生payload・本文は格納しない。キー版は再利用/改名しない。既存DBに冪等表が存在しないことをV3前に確認し、未知データを暗黙に埋めない。
- 個別operationは既存OpenAPI operationIdを内部定数として採用する候補：create/update/retire Product, Sku, Brand, ProductCategory, TaxClassification（各3）、create/update TaxRate, SkuCost（各2）の大文字小文字を含む正確な19値。CSVは receiveProductImport/importProducts の2値を予約し、既存契約のままNULL鍵版を許容する。SQL CHECKとJava enumは一致; 未知operationを拒否。CSVの実装自体は別Issue。
- statusは個別の成功確定 `SUCCEEDED` のみ。CSVも冪等操作の成功応答（INVALIDの受領結果を含む）は操作自体の成功であり、取込業務状態は既存ProductImportの責務。この内部識別値は候補で、CSVのHTTP/状態/保持契約を変えない。
- SHA-256/HMAC-SHA-256は64桁小文字hex、PKの各文字列はCOLLATE "C"。版>=0、UUID/時刻NOT NULL; 監査UUIDv7は生成側が保証（復元済IDに再採番しない）。監査の資源種別は PRODUCT/SKU/BRAND/PRODUCT_CATEGORY/TAX_CLASSIFICATION/TAX_RATE/SKU_COST、actionは CREATED/UPDATED/RETIRED 候補（発行する監査の事実に対応）。resource_idに多種資源の誤ったFKは作らない。auditの内部actor_refとreason_codeは1〜上限コードポイント、NUL/不正Unicode拒否、PII禁止、原価値なし。unique(resource_type,resource_id,version) は1版1監査のDB最終防御として提案する（同版に二操作を付けない）。INDEX(resource_type,resource_id,occurred_at)、idempotency_records(expires_at,operation)。公開7表のpublicationに含めない。
- individual request_digestはHMAC、CSVは現行のファイル等からのdigestで区別する。外部キー管理の鍵ローテーションで複合PKを変えない。監査への原価値書込みを許すJSON等の新規列は作らない。

## 3. Adapter / transaction の候補

`MutationIdempotency`（Application協働部品、業務Serviceを増やさない）は現在認可済みの入力からキー照合と処理権/再送結果を提供する。JDBCアダプタは `tryInsert(record)`, `lookupForUpdate(scope)`, `finalizeExpiry(scope, expiresAt)`、`append(audit)` の内部操作のみ。Applicationの技術的ポートとして定義し、Domainの業務Repositoryとは分離する。戻り値は内部結果ID/確定記録のみ、本文/HTTP DTOを保持しない。実装メソッド名はレビュー後に固定。TXなし/READ COMMITTED以外/別データソースでは拒否する。既存業務ServiceのTXを使い、REQUIRES_NEW・自動commitで先行記録だけ確定させない。

1. 認証・現在の対象/操作認可・構文/許可項目検証後、主体scopeと操作・キーからPKを計算。まず照合し、既存記録がなければ現行鍵版・digestとサーバー割当result_idを準備。 `INSERT INTO ... ON CONFLICT (actor_scope_hash, operation, key_hash) DO NOTHING` を同一TXで実行（暫定expires_atは処理開始時+90日、永続化されるのは成功確定した行のみ）。既存/競合時は独立した次statementで `SELECT ... FOR UPDATE`、その時のClockを用い期限内か判定。INSERT競合後に期限削除等で行が見付からないときは同じ要求内で再INSERTしない（409/安全な再確認）。同時リクエストの未commit行は一意索引で待ち、先行rollbackなら待機側が初回になる。確定済み期限切れは409、削除後の後日の要求が新規になり得ることは既存契約通り、クライアントは期限後再送しない。
2. 既存行があれば記録の鍵版だけでHMACを再計算し一定時間比較。違う入力409。鍵不在・壊れた記録・結果不明は障害としてfail closed、決して新規処理へフォールスルーしない。現在の対象認可、許可された表現/ETagと結果IDの整合を再確認し、初回operationの成功コード（POST 201＋Location、PATCH 200、DELETE 204）を返す。認可/結果取得失敗で古い値・原価・未認可本文を返さない。古いIf-Matchは同じ成功済み入力の再送判定後にだけ許容し、初回の版判定を迂回しない。
3. INSERT成功側だけ現在のDomain/Repositoryで参照・状態・版を検証し保存。変更された各資源の版更新を比較し監査を追記（新規版0を含む、親/変更SKU/廃止子/原価の期間クローズ等）。未変更・再送時には追加監査しない。成功確定時のClock（マイクロ秒）から90日を `expires_at` に同一TXで更新し、業務・監査・冪等の全件commit/rollback。物理commit完了時刻をTX内から未来に正確に取得できないので「成功確定時」は最終成功記録生成時刻と定義する候補。commit応答喪失は同じキーで確認し成功を推測しない。最終UPDATE行数1を必須にする。期間は90×24h、境界 now>=expires_at で失効。
4. Cleanupは別ログインが所有者定義の期限削除関数のみを実行。個別operationの期限行だけ（DB Clockの実時刻、expires_at<=現在）収集削除、一定件数の短いTXに分ける。 `SECURITY DEFINER`・固定search_path・完全修飾表・引数から任意期限/SQLを取らない・PUBLIC EXECUTE revoke・関数所有者のみALTER可。CSVの子行/結果/冪等の連動削除は#129専用処理とし、本関数に含めない。行ロックと削除競合を実PGで検証する。

## 4. 型付きdigest と鍵管理候補

- actor_scope_hash = SHA-256（信頼済みissuer・安定主体ID・client名前空間を長さ付きUTF-8で衝突なく連結）、key_hash = SHA-256（HTTPで検証された元の文字列のUTF-8、trim/NFCなし）。actor_refはSecurityContext由来の非PII内部識別値、issuer/subject/clientの生ログは出さない。主体/クライアント同定方式の既存認証契約に揃え、同じログインのトークン更新でscopeが変わらないようにする。
- request_digest = HMAC-SHA-256(版対応の鍵, canonical typed mutation bytes)。固定フォーマット識別子＋operation＋対象Path UUID（子SKUは親IDも）＋If-Match版/欠落＋理由＋許可済みtyped inputを長さ付き/型付きで区切る。JSONのプロパティ順や表記空白を同じ型値へ変換し、NULLと欠落/配列順/文字列のコードポイント差は保持し、重複/未知フィールドは拒否。整数型は既存契約の正準表現。サーバー生成ID/Clock・raw token・生キーは入力digestに含めない。型付き入力の具体field setは各UC実装時にテストで固定（PATCHで欠落をnull扱いしない）。既に発行したv1のcanonical formatは変更しない。別方式を導入する場合は独立のフォーマット/版移行設計を要求する。
- DB外の資格情報ストアに現行のキー版ID、旧版含む鍵（各独立した32bytes以上の暗号乱数を候補）、版を登録する。環境別分離、監査/設定出力やequals/toString経由で鍵/生入力非露出。初回は現行版、再送はレコードの版のみ。鍵を取得できない場合はfail closed。独立した既存PK hashは不変。全runtimeが「現在＋旧＋次」鍵を認識する状態を先に配布→新規の現行版切替→旧版書込みノード停止/完了確認→その版の全保持行消滅かつ同時TXなしを確認→旧鍵失効。期限切れと削除境界をまたぐ記録は新規扱いの既存契約に従う。期限切れ行が残っている間は旧鍵を保持し、削除の遅延で早期破棄しない。ロールバックで現行版を戻す時も既存版を保持。鍵の漏洩時は勝手に再実行できる代替照合を作らず、運用判断・該当キーfail closed。
- 実鍵値/具体Secretsストア/ネットワーク権限は実環境で別確認し、この設計のために生成・設定変更しない。

## 5. DB所有者分離（既存volumeを含む移行案）

役割名は候補。 `product_master_owner` は新規migration専用LOGIN（superuser/CREATEDB/CREATEROLE/REPLICATION/BYPASSRLSなし）、`product_master_app` は既存業務runtime LOGIN、`product_master_cleanup` は専用掃除LOGIN。相互のmembership/SET ROLE権限なし。所有者の資格情報はruntimeコンテナへ渡さない。別migration runnerを先に起動（Flyway資格情報・ツール詳細は運用レビュー）、完了を検証してからアプリ起動、runtimeのFlyway起動を停止。管理者接続・DDL実行をこの候補で行わない。

| 対象 | owner | app | cleanup |
|---|---|---|---|
| DB / schema | 専用DB CONNECT、必要schema作成/管理、所有 | CONNECT＋USAGE、CREATEなし | CONNECT＋USAGE（関数呼出用） |
| 商品既存6表 | 所有・migration | SELECT/INSERT/UPDATE、必要なロック。物理DELETEなし | なし |
| master_audits | 所有 | INSERTのみ、SELECT/UPDATE/DELETE/TRUNCATE/ALTER不可 | なし |
| idempotency_records | 所有 | SELECT/INSERT、expires_at列だけUPDATE（確定時更新・FOR UPDATEに必要）。DELETE/TRUNCATE/ALTER不可 | 表への直接権限なし |
| cleanup function | 所有 | EXECUTE不可 | EXECUTEのみ |
| public.flyway_schema_history | 所有 | なし | なし |

現行の原価はAPI用途別認可で同じ商品master DB runtimeから扱う。EC/基幹にapp認証情報を付与せず、原価専用APIの認可・公開projection分離は既存契約のまま。

1. **新規DB**：DB管理者の初期化で3ロールと必要権限のみを作る。migration ownerがV1/V2/V3を順番に実行し、V3で明示GRANT（将来表を自動で全許可しない）。DB publicロール、不要CREATE/一時schema・関数EXECUTEなどの継承権限を監査し無効化。所有者のみがFlyway default-schema public に履歴を書ける。
2. **既存volume**：アプリ停止→バックアップ・現在接続/DB/所有者/適用済migration・ACLを特定→管理者が対象DB内でのみ、product_master schemaと既存V2の6表（索引の所有は表に追随）、public.flyway_schema_historyの所有者を新ownerへ譲渡→appの所有権・DB CREATE/public CREATE・管理者role membership・将来default privilegeを確認して除去→ownerで既存Flyway checksum検証→V3適用→明示grant→app再起動。REASSIGN OWNEDや他DBの包括変更、V1/V2書換え、ボリューム削除で回避しない。未想定のオブジェクトや所有者があれば中断し別途移行範囲確認。
3. マイグレーション失敗時はruntime書込を再開せず、rollback可能なDDLを同一TXで行い状態を検証。旧runtimeに所有権を戻すことを通常ロールバック手順にしない。実データありの既存volume移行は別の実行承認・復元手順が必要。運用の手順を文書化し、smokeは新規/既存ボリューム両パターンと明示権限を試す。

## 6. 受入・残りの承認

- 追加鍵版列（NULLはCSVのみ）、内部operation/status/監査種別・action、版unique、期限掃除関数と専用所有者/cleanup/CLOCKの具体方式が今回の**PO設計レビュー対象**。二表の追加列以外は既存ERD。現行role/Compose/Smokeの修正も一つの実装スライスとして必要。
- 先行実装：V3＋鍵版/権限＋アダプタ/型付きdigest・監査、実PG。V3 Harness file list追加等で発生するPOM指紋は実測・別承認、台帳に勝手に追加しない。使用する鍵供給設定は別途確認。API/業務Service/Method Securityの実装は後続。CSVは本候補の対象外。
- 実PG: 同一キー並行一件・異入力409、異主体/異operation独立、rollbackで三種記録と商品更新ゼロ、応答喪失後の同一結果ID、期限の直前/一致/直後とcleanup競合（競合再挿入不可）、現行/旧鍵切替・旧鍵不在fail closed、キー識別子を変えてもPK一致、原価値またはpayload/秘密非保存。既存版0/変更SKU/親/廃止子/原価旧版クローズに監査1行、再送時追加なし。
- role試験：appで監査INSERT可・SELECT/UPDATE/DELETE/TRUNCATE/ALTER不可、冪等INSERT/SELECT/expiry UPDATE可・他列UPDATE/DELETE/ALTER不可、cleanupで関数のみ（未期限行・CSV・監査・原価に触れない）、所有者のみmigration、runtime資格情報のみの起動、既存volumeデータ保存・Flyway履歴検証、EC公開7表外・EC/runtime間アクセス拒否。
- HMAC単体：固定既知ベクトル、JSON表記順同一、NULL/欠落・配列順・Unicode完全一致・If-Match・理由・対象IDを変化させるとdigest不一致、鍵版変更と旧鍵検証、低エントロピー原価をhashのみで検証できない（レコードにHMAC鍵非保持）、ログ安全。再送の現在認可済み表現/元HTTP status/Location/ETag・権限喪失や結果欠損fail closedは後続API統合試験必須。

以上は候補文書のみ。DDL・権限・Javaアダプタの実装を未承認の列/roleに依存させず、採否を決めてから進める。
