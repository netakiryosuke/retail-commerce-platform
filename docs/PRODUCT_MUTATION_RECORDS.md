# 商品マスタの更新証跡・冪等性（#50：実装前の設計補足候補）

[商品マスタ詳細設計](PRODUCT_API_ERD_USECASES.md)（#50）・[商品API](api/product.openapi.json)・[共通エラー契約](api/PROBLEM_DETAILS.md)を正本とする。本書は承認済みERDの `master_audits` / `idempotency_records` を実装する前の詳細化候補であり、以下の未確定項目は設計レビュー後に確定する。既存APIやDBへの変更は本PRに含めない。

## 既存契約

- 全書込メソッドは検証済みSecurityContext、操作別権限、Idempotency-Key（16〜128文字）、X-Reason-Code（1〜64文字、PII不可）を必要とする。更新/廃止は対象の強いIf-Matchを追加する。登録ID・版・時刻はサーバー側が決定する。
- `master_audits` は追記のみ。原価、トークン、生キー・生payloadを記録・ログ・共通監査出力に含めない。`idempotency_records` は主体/操作/キーの複合PK、同じキーの別入力は409、結果本文を保存しない。どちらも非公開表であり、EC logical replicationに含めない。
- 商品内の色/サイズは完全一致、NULL同値。文字列値をtrim・NFC・大小文字/全半角変換しない。参照マスタ、SKU・分類階層・原価期間は承認済み制約とロック順序を維持する。

## 永続化の範囲（既存ERD、次の実装PR）

| 表 | 列（設計書の名前・型を維持） |
| --- | --- |
| `product_master.master_audits` | id UUID PK、resource_type VARCHAR(32)、resource_id UUID、version BIGINT、actor_ref VARCHAR(200)、action VARCHAR(32)、reason_code VARCHAR(64)、occurred_at TIMESTAMPTZ |
| `product_master.idempotency_records` | actor_scope_hash VARCHAR(64) / operation VARCHAR(64) / key_hash VARCHAR(64) 複合PK、request_digest VARCHAR(64)、result_id UUID、status VARCHAR(32)、expires_at TIMESTAMPTZ |

実装時の新規V3 migrationは全列のNULL可否、版の非負・許容範囲、各固定識別値のCHECK、actor_scope_hash/key_hash/request_digestの小文字16進64桁CHECK、文字数制約を確定する。タイムスタンプは既存JDBCの精度方針と揃え、生成時刻はClockからマイクロ秒単位で決定する。外部指定のサブマイクロ秒値は拒否する。監査IDはUUIDv7。テーブルを公開レプリケーション対象に追加しない。監査の更新/削除口をRepositoryに提供しない。DBで追記制約・最小権限を担保する方式は既存Flyway/runtime DBロールの所有権を確認し、所有者が無効化できる制約を独立のアクセス境界と称さない。

## トランザクション案（承認待ち）

1. 認証・対象/操作の認可、キー・理由・If-Match・入力の構文検証を先に行う。再送時も認可を省略しない。主体の内部参照をSecurityContextから取得し、任意の外部actor文字列を受け取らない。
2. 操作を固定の内部識別子で識別し、主体・キー・固定された型付き要求のdigestを算出する。digestには対象ID、操作、許可された入力値（NULL/欠落を区別）、If-Matchの版、理由を含める。サーバー生成ID・時刻は含めない。JSONの空白・オブジェクトキー順は業務入力差としないが、文字列や配列の値/順序は変換しない。型・区切りの曖昧な文字列連結は使わない。
3. READ COMMITTEDの一つの業務TXで、複合PKへのINSERT（ON CONFLICT DO NOTHING）によって処理権を獲得する。新規作成のresult_idはサーバーで先に割り当て、更新/廃止のresult_idは対象IDとする。既存レコード競合時は同じTXでレコードを再読/ロックし、digestが違えば409。同じ入力で既に確定した記録なら再実行しない。結果不明の外部通信や別トランザクションでの先行確定は作らない。
4. 新規処理権を得た場合だけ、既存Domain・Repositoryの契約で参照/状態/版を再検証して保存する。監査追記と冪等結果を同じTXで確定する。例外時は業務データ・監査・冪等記録がすべてロールバックされる。途中状態を別TXでコミットしない。DB結果不明時は同一キーによる既存結果照会を使い、別キーで自動再実行しない。
5. 監査には確定した資源IDと版・固定操作・検証済み非PII actor_ref・理由コード・発生時刻だけを追記する。原価値や成功レスポンスを保存しない。提案として、集約変更で版が進んだ商品/SKUそれぞれを記録し、論理廃止や原価先行版の期間クローズも変更資源として追記する。
6. 同一キーの並行実行、DB障害・強制例外、再送・異なる入力・別主体/操作、古い版・権限失効、原価非露出を実PGで検証する。通常成功の監査・冪等・業務行を個別コミットしない。

## レビューで確定が必要な点

以下を未確定のままMigrationのCHECKやAPI実装へ埋め込まない。

| 論点 | 提案と理由 |
| --- | --- |
| 固定識別値 | まず商品/ブランド/分類/税分類/SKU/税率/原価の各承認済み書込UCに一対一の固定operation、資源種別と操作（登録・変更・廃止等）を割り当てる。成功した処理だけがコミットされる単一TX方式なら、永続statusは成功確定の1種類でよい。正確な定数名と将来CSVの追加方法を一緒に確定する。 |
| 再送時の表現 | 本文を保存しない契約のため、後続変更後に最初の本文・ETagをそのまま返すことはできない。#129のCSV受付と同様、同一成功済みキー・同一digestは元のresult_idを用いて現在の許可されたリソース状態/ETagを返す（初回と同じ成功status、論理廃止は204）。古いIf-Matchでも同じ成功済み要求なら再実行しない。別要求は409または既存版競合。現在結果が取得できなければfail closed。全個別APIに適用してよいかPO確認が必要。 |
| 有効期限・再利用 | `expires_at` は既存ERDにあるが、個別APIのTTL・期限後のキー再利用・記録削除条件が未確定。最初は運用で決める有限のTTL、期限切れ記録を黙って新規実行しない（保有中409）を推奨。安全な削除・再利用条件が確定するまで自動削除を追加しない。 |
| digestと機密性 | ハッシュ値は既存SHA-256の64桁表現。ただし低エントロピーの原価・理由を含む要求を単純SHA-256で保存するとDB流出時に推測され得る。原価書込前に鍵付きHMAC-SHA-256等、鍵の保管/版/ローテーションと既存ERDとの整合を設計レビューで確定する。非公開表であってもハッシュと入力はログに出さない。 |
| 監査粒度と権限 | 変更された資源ごとの版・操作を追記する案と、DBの最小権限/追記制約の運用方法。現行専用DBロールの役割分離が必要なら、その変更範囲・移行を別に設計する。 |

設計承認後、V3 migration・永続化port/JDBC・競合/ロールバック実PG試験を先に小粒PRとして実装する。POMの検査対象追加はHarnessの実測指紋・承認を経る。業務ApplicationServiceの書込、Method SecurityとHTTP Problem Detailsの有効化はこの永続化契約が確定してから行う。
