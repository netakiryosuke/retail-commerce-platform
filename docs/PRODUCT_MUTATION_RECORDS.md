# 商品マスタの個別更新：監査・冪等性の設計補足案（#50）

[商品マスタ詳細設計（UC・API・ERD）](PRODUCT_API_ERD_USECASES.md)／[商品API](api/product.openapi.json)／[共通エラー契約](api/PROBLEM_DETAILS.md)。承認済みERDの `master_audits` / `idempotency_records` を実装する前の補足候補。個別APIの4点を確定するための設計レビューであり、API実装・DDLはまだ変更しない。

## 既存契約と実装境界

- 全書込は検証済みSecurityContext、操作別認可、Idempotency-Key（16〜128文字）、X-Reason-Code（1〜64文字、PII不可）。更新/廃止は対象の強いIf-Match。ID・版・時刻はサーバー管理。
- 監査は追記のみ、冪等は主体/操作/キー複合PK、同じキー別入力409、成功本文を保存しない。原価、生キー・生payload・トークンを共通監査やログへ出さず、両表をEC公開レプリケーション対象に含めない。
- 色/サイズの完全一致・NULL同値、許可項目・各Domain不変条件と既存参照/階層/原価のロックを維持する。型付きdigestに対象ID・操作・入力（NULL/欠落を区別）・If-Match・理由を含める。JSON構造の表記差だけを正規化し、文字列・配列値を変換しない。サーバー生成ID・時刻は含めない。

| 既存ERDの表 | 列 |
| --- | --- |
| `master_audits` | id UUID PK、resource_type VARCHAR(32)、resource_id UUID、version BIGINT、actor_ref VARCHAR(200)、action VARCHAR(32)、reason_code VARCHAR(64)、occurred_at TIMESTAMPTZ |
| `idempotency_records` | actor_scope_hash VARCHAR(64) / operation VARCHAR(64) / key_hash VARCHAR(64) 複合PK、request_digest VARCHAR(64)、result_id UUID、status VARCHAR(32)、expires_at TIMESTAMPTZ |

物理命名・文字数・非負版・小文字16進64桁等の既存制約を維持する。監査IDはUUIDv7、生成時刻はClockからマイクロ秒単位。各書込UCに固定operationを割り当て、資源種別と登録/変更/廃止等は内部定数とする。名前は実装時にCHECKと同じ定義へ揃える。

## 同一トランザクションの処理案

1. 毎回、現在の認証・対象/操作の認可と入力の構文検証を行う。主体はSecurityContext由来の内部参照。
2. READ COMMITTEDの業務TXで複合PKへのINSERT（ON CONFLICT DO NOTHING）により処理権を確保する。競合時に同一TXで記録を再読/ロックし、digestが違えば409。登録result_idはサーバーで先に割り当て、更新/廃止は対象ID。先行記録は同一TXでのみ存在し、成功以外の途中状態を単独コミットしない（永続statusは成功確定の1種類）。
3. 新規処理権を得た場合だけ、既存Domain/Repositoryでロック下の参照・状態・版を検証して保存し、監査追記・冪等確定まで同じTXでコミットする。失敗時はすべてロールバック。結果不明は同じキーで確認し、別キーで自動再実行しない。
4. 同一キー並行、別入力/別主体/別操作、途中rollback・コミット応答喪失・期限・権限失効・原価非露出・権限境界を実PGで検証する。

## 確定したい個別APIの4点（推奨案）

| 論点 | 推奨・理由 |
| --- | --- |
| 1. 再送の応答 | 同じ成功済みキー・digestは再実行せず、元のresult_idから現在の許可されたリソースと現在のETagを返す。HTTP成功statusは初回と同じ（POST 201＋Location、PATCH 200、DELETE 204）。同じ要求の古いIf-Matchは許容し、別要求/別入力は既存409/412。本文保存禁止なので当時の本文に戻せない場合も現在状態を明示できる。現在の結果取得に失敗した場合はfail closed。 |
| 2. 保持期限・再利用 | 個別APIも成功確定時から90日を推奨（CSVの既存運用期間と揃え、長い障害復旧に対応）。期間内は再送保証、期限切れ記録が残っている間は409とし、黙って再実行しない。期限以降は権限限定の一つの定期削除処理で削除し、削除後のキーは新規扱いになり得ることを明記。クライアントはキーを再利用しない。失効後の自動再送はしない。 |
| 3. digestの秘匿・鍵交代 | 低エントロピーの原価等を推測されないよう、個別APIのrequest_digestはHMAC-SHA-256（64桁hex）を推奨。複合PKのactor_scope_hash/key_hashは既存SHA-256の表現を維持し、キー交代で同一キーの照合点が変わらないようにする。鍵はDB外の資格情報管理で保管。digestの鍵版を記録する追加方法はERD変更の別途承認を要する。新規は現行鍵、再送は記録の鍵版で照合し、旧鍵は対応記録の保持終了まで維持。鍵不在はfail closedで再実行しない。 |
| 4. 監査粒度・DB権限 | 版が進んだ資源ごとに監査1行（商品と変更SKU、廃止の子、原価先行版の期間クローズを含む）。操作/理由/actor_refは同じTXの事実、原価値は載せない。Flyway用の所有者とruntimeを分離し、runtimeには監査INSERTのみ（更新・削除・ALTER不可）、冪等に必要な操作だけ付与。期限削除は専用権限。現状ロールが所有者の場合は別途移行を設計し、所有者が無効化できるtriggerを権限境界と称さない。 |

## CSV取込（#129）には変更なし

[承認済みCSV設計](PRODUCT_CSV_IMPORT.md)の24時間プレビュー、created_atから90日の結果/対応冪等記録保持、同一入力で同じimportIdの現在状態・ETagへの再送、受付201/確定200、失効時410、削除後404を維持する。ファイルSHA-256・テンプレ版・理由を含む既存digest契約も変更しない。本書の個別APIの提案をCSVに上書きしない。

承認後に必要なDBロール/鍵版の設計差分を確定し、V3 migration・port/JDBC・実PG試験を先行する。POM追加はHarness実測指紋を別途承認する。業務書込・Method Security・HTTP有効化は後続。
