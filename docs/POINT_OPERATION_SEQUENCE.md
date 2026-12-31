# ポイント操作の口座非依存記録と履歴順序（#86・設計補足案）

[ポイント詳細設計](POINT_API_ERD_USECASES.md)（#145/#155）における次の二つの実装上の差異を、Consumerや予約永続化を有効にする前に確定する。既存契約・DDLはこの設計案で変更しない。

## 1. 0pt初回成立と口座外の操作記録

既存ERDは `point_operations.member_id` を `point_accounts.member_id` へのFKとしている。一方、同じ設計書2.1は、信頼済みECの初回 `OrderAccepted`（sequence=1、0pt、予約なし）の参照と受信済み順序を、架空の口座や予約を作らずに記録すると明記している。口座未作成の会員では両方を実施できない。

**推奨：** `point_operations.member_id` は正本会員ID（UUID NOT NULL）として保持し、口座への直接FKを外す。正本会員の照合・認証は既存のConsumer/ApplicationService境界で維持する。実口座への更新・予約紐付け等、口座依存の操作には別のnullable account参照（例えば `account_member_id`、口座へのFK、非NULL時はmember_idと一致）を追加する。その必要性は操作種別・結果の検証で判断し、0ptで初回記録だけを行う処理は口座参照をNULLにできる。実残高・履歴・予約を変更する操作や、実口座に対する確定拒否・無変更の冪等結果にも、実口座を照合したうえで口座参照を保持する。口座外で確定した結果は口座参照をNULLのまま保持し、後から口座が生成されても紐付けを変更しない。`account_member_id` は実口座へのFKと非NULL時の `member_id` 一致を必須とし、操作側に `UNIQUE(operation_key, account_member_id)`、履歴側に `FOREIGN KEY(operation_key, member_id) REFERENCES point_operations(operation_key, account_member_id)` を設ける（履歴のmember_idは実口座FK、NOT NULL）。これにより口座非依存の操作へ後から履歴を付けることもDBで拒否する。

イベントID/業務キー/注文ID+sequenceの一意性、同一キー異入力の隔離、初回OrderAccepted後の先行順序検証は変更しない。未知注文の後続出荷で初回参照を捏造せず、正規の実付与時だけ口座を生成する。

## 2. 同時刻の履歴・予約を因果順で復元する方法

公開履歴の安定表示順 `(occurred_at, id)` と、実際の口座更新順は別である。現ERDの `point_transactions.sequence` は同じoperation内の順番だけ。別操作が同時刻に成立した場合、UUIDv7の大小や外部の注文sequenceで会員単位の因果順序を推測できない。DomainのPointMutationは同じ操作内の履歴順序と、既存予約リストに新規予約を追加する関係を検証する。

**推奨：** 実口座を変更する操作記録に内部の `account_version_before` / `account_version_after`（BIGINT）を追加する。口座ロック内で既存Domain版から決め、両値は同時に非NULLでafter>before、`(account_member_id, account_version_after)` は一意。確定拒否・無変更の冪等操作や口座外の初回成立は両値NULLとし、版を進めない。一意性・注文順序記録はそのまま。実口座の最初の正規付与は空口座の版0を起点として、最初の変更記録のbefore=0と、その付与結果のafterを根拠にする（架空口座や人工の先行操作は生成しない）。以降の変更記録は直前のafterと次のbeforeが一致し、操作内のDomain版増分も照合する。台帳再構成はこの連鎖を検証し、操作内は既存sequenceを用いる。予約の初回作成順も対応するRESERVE履歴の操作版から導き、UUID/時刻の偶然の順に依存しない。公開検索の日時/ID順は維持する。

この補足のレビュー前に、既存版・歴史を後付け推測しない。履歴に必要な順序/口座参照が欠損している場合は内部整合性障害として扱う。既存データが発生していれば、移行時に承認済み根拠から整合を証明してから新制約を適用する。架空の口座・操作・版を作らない。

## 受入

- 実口座のない正規0pt初回OrderAcceptedを記録し、口座/予約未作成のまま同一再送と順序競合を試験。正規の後続初回付与から口座を作成し、未知注文・異なる会員・順序飛ばしを拒否/保留。
- 同時刻の複数注文・操作、予約2件、期限処理を含む複合操作を実PGの同一口座ロックで実行。版連鎖・操作内sequence・B/R/A/D/c・予約履歴を再構成し、版/順序欠落・重複・別会員参照を拒否。
- API・イベントwire・既存公開履歴順・既存業務判断は変更しない。確定した物理DDL・POM検査対象/実測指紋の承認は別実装PRで行う。
