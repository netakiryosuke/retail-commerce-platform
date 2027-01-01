# ポイント基盤 API・ERD・ユースケース（詳細設計候補）

[業務規則](POINT_LIFECYCLE.md) ／ [API定義書一覧](api/point/README.md) ／ [OpenAPI](api/point.openapi.json)
#17、会員設計#115/#120の共通設計判断に合わせる。#18/#19の返品・イベント契約の最終承認後に業務実装開始。会員本人と従業員は既存BFF、EC・会員基盤間はM2M、BrowserからSpring直接通信なし。

## 1. ユースケースとアプリケーション層

```mermaid
flowchart LR
  C["顧客（仮/本会員）"]
  E["EC backend"]
  K["EC order event Consumer"]
  A["会員管理スタッフ"]
  M["会員基盤"]
  R["付与率管理者"]
  subgraph P["ポイント基盤"]
    subgraph PA["ポイント口座サービス / PointAccountApplicationService"]
      U01(["UC01 残高照会"])
      U02(["UC02 履歴検索"])
      U03(["UC03 履歴照会"])
      U04(["UC04 使用予約"])
      U05(["UC05 予約検索"])
      U06(["UC06 予約照会"])
      U07(["UC07 予約解除"])
      U20(["UC20 注文成立で予約紐付け"])
      U08(["UC08 出荷で消費・付与"])
      U09(["UC09 取消で解放"])
      U10(["UC10 返品で返還・取消"])
      U11(["UC11 ポイント調整"])
      U12(["UC12 口座閉鎖準備"])
      U13(["UC13 口座閉鎖状態照会"])
      U14(["UC14 口座閉鎖確定"])
      U15(["UC15 口座閉鎖準備取消"])
    end
    subgraph ER["付与ルールサービス / EarnRuleApplicationService"]
      U16(["UC16 付与ルール検索"])
      U17(["UC17 付与ルール照会"])
      U18(["UC18 付与ルール版登録"])
      U19(["UC19 付与ルール将来版更新"])
    end
  end
  C --> U01 & U02 & U03
  E --> U01 & U04 & U05 & U06 & U07 & U16
  K --> U20 & U08 & U09 & U10
  A --> U01 & U02 & U03 & U11
  M --> U12 & U13 & U14 & U15
  R --> U16 & U17 & U18 & U19
```

PointAccount集約に予約・履歴・期限世代・調整・退会精算の不変条件を凝集する。UCは原則として利用者の目的とApplicationServiceの公開業務メソッドを一対一に対応させ、照会・検索・解除など目的が違う操作を一つにまとめない。同じ業務操作を複数Actorが実行する場合は、同じUCを参照し権限だけを区別する。操作毎にApplicationServiceクラスを分けず、口座のロック/一貫性を共通化する。別AggregateのEarnRuleだけ別クラス。イベントConsumer/ControllerはInfrastructure/Presentationの入口でApplicationServiceを呼ぶ。FatServiceの問題が実際に出た場合だけ分割検討。ApplicationServiceはMethod Security、認証済主体はSecurityContextから取得しController引数にActor/MemberViewを設けない。保有残高・利用資格は会員基盤の最新 GET /member-eligibilities/{memberId} と整合し、会員資格自体をポイント側で独断しない。会員退会prepareと購入受付制御を用いる。生token/PIIをDomain・ログへ入れない。

| UC | ApplicationService / Javaメソッド署名案 | 責務 |
|---|---|---|
| 01 | PointAccountApplicationService / PointAccountEvaluation lookup(MemberId memberId) | 本人/スタッフ/許可EC M2Mの対象権限。期限評価、残高・予約・利用可能。GETは履歴へ失効を追記せず現在有効額を計算、次回変更時に実失効記録 |
| 02 | 同上 / Page<PointTransaction> searchTransactions(MemberId memberId, Instant from, Instant to, PointTransactionKind transactionKind, Pageable pageable) | 本人/担当者のみ、認可範囲・安定順ページング |
| 03 | 同上 / PointTransaction lookupTransaction(PointTransactionId pointTransactionId) | 本人/担当者のみ、単一履歴の対象認可・Location解決 |
| 04 | 同上 / PointReservation reserve(MemberId memberId, CheckoutId checkoutId, AttemptId paymentAttemptId, long points, IdempotencyKey idempotencyKey) | EC M2M、最新本会員資格・購入受付・残高/期限/同一キー、口座ロック |
| 05 | 同上 / List<PointReservation> searchReservations(CheckoutId checkoutId, AttemptId paymentAttemptId) | EC M2M、応答喪失時に一意なcheckout/attemptで検索 |
| 06 | 同上 / PointReservation lookupReservation(ReservationId reservationId) | EC M2M、予約IDから確定状態を照会 |
| 07 | 同上 / PointReservation release(ReservationId reservationId, ReleaseReason releaseReason, Optional<OrderId> orderId, IdempotencyKey idempotencyKey) | EC M2M、成立/非成立時の補償競合、同一業務キー |
| 20 | 同上 / void updateFrom(OrderAcceptedEvent orderAcceptedEvent) | Consumer専用、元予約・会員・checkout・使用pt照合、orderId固定と順序記録を同一TX。0ptなら受信済み順序のみ |
| 08 | 同上 / void updateFrom(ShipmentEvent shipmentEvent) | Consumer専用、受信認証/イベント検証・元業務キー・予約消費/付与を同一TX |
| 09 | 同上 / void updateFrom(CancellationEvent cancellationEvent) | Consumer専用、受信認証/イベント検証・元業務キー・予約解放を同一TX |
| 10 | 同上 / void updateFrom(ReturnEvent returnEvent) | Consumer専用、受信認証/イベント検証・元業務キー・元配賦/数量照合と返還/取消を同一TX |
| 11 | 同上 / PointTransaction adjust(MemberId memberId, long delta, AdjustmentKind adjustmentKind, String reasonCode, IdempotencyKey idempotencyKey) | 従業員専用調整権限/MFA、監査/状態/期限。不正な任意残高書換えなし |
| 12 | 同上 / PointAccountClosure prepareClosure(WithdrawalRequestId withdrawalRequestId, MemberId memberId, EcQuiescenceReference ecQuiescenceReference, IdempotencyKey idempotencyKey) | 会員基盤M2M、正規requestId、EC取引静穏確認、口座準備 |
| 13 | 同上 / PointAccountClosure lookupClosure(WithdrawalRequestId withdrawalRequestId) | 会員基盤M2M、正規requestIdの進捗・結果照会 |
| 14 | 同上 / PointAccountClosure commitClosure(WithdrawalRequestId withdrawalRequestId, IdempotencyKey idempotencyKey) | 会員基盤M2M、正規requestId・閉鎖・精算・再送 |
| 15 | 同上 / PointAccountClosure abortClosure(WithdrawalRequestId withdrawalRequestId, IdempotencyKey idempotencyKey) | 会員基盤M2M、正規requestId・退会未確定の準備取消・再送。別基盤の準備不成立等で会員側が退会を中止した場合にPREPARED→ACTIVEへ戻す。COMMITTED後の再開・タイムアウトによる自動取消は不可 |
| 16 | EarnRuleApplicationService / Page<EarnRule> search(Instant effectiveAt, Pageable pageable) | EC M2Mの有効版選択、管理者の通常検索、安定順ページング |
| 17 | 同上 / EarnRule lookup(EarnRuleId earnRuleId) | スタッフ管理権限、単一版の照会 |
| 18 | 同上 / EarnRule register(EarnRule earnRule, IdempotencyKey idempotencyKey) | スタッフ管理権限、永続版の重複禁止・有効期間 |
| 19 | 同上 / EarnRule updateFuture(EarnRule earnRule, long expectedVersion, IdempotencyKey idempotencyKey) | スタッフ管理権限、将来版のみ・採用版不変 |

HTTP操作とUCは必ずしも一対一ではない。退会処理のCOMMITTED/ABORTED更新は同一PATCHで受け付け、入力状態からUC14/UC15のメソッドを選択する。UC20・UC08〜10はイベント経由のためHTTP API一覧に載らない。ポイント口座の更新元であるイベントを引数とする updateFrom のオーバーロードとし、各イベント型の業務目的と副作用はUCで区別する（注文成立は予約紐付け、出荷は消費・付与、取消は予約解放のみ、返品は返還・付与取消）。

口座閉鎖準備（UC12）でポイント口座の新規利用を止め、他基盤の条件も成立したら確定（UC14）で精算・閉鎖する。会員基盤が退会を中止する場合のみ未確定の準備を取り消す（UC15）。通信断で結果が不明な場合は照会（UC13）で確認し、確定済み退会を取り消すことはない。顧客の退会後の復活機能ではなく、退会処理の整合性を保つM2M業務操作である。PointAccountClosure（ポイント口座閉鎖処理）はHTTP DTOではなく、会員基盤からの依頼と確定/取消までの状態を保持するDomainエンティティ。requestIdは会員基盤の退会受付IDを使用する。通常の有効期限失効とは別の業務。

ApplicationService・RepositoryはDomain（PointAccount/PointReservation/PointTransaction/EarnRule/PointAccountClosure）と意味ある値を返す。ControllerはHTTP Request/Response変換、普通のオーバーフェッチはBFF、履歴の操作者/監査詳細は認可されたスタッフのみ。外部資格照合・EC静穏照合はポイントDBロック外、同一口座の状態/版、予約、履歴、冪等記録は同一TXで検証・更新。参照は利用可能額の状態評価のみ、期限到来後の次回状態変更時に失効履歴を同じロック下で永続化。予約rと実在元原資cを区別。失効のみでDを増やさず、閉鎖世代の解除は最新cだけを失効、保証r−cの解放は残高減算しない。出荷はr全額消費、c不足はA/Dで精算。詳細はPOINT_LIFECYCLE §4。操作途中の別基盤障害を成功扱いしない。

### UC01 PointAccountEvaluationの業務評価・HTTP表現（#250・PO確認済み）

- PointAccountApplicationService.lookup(MemberId memberId) は PointAccountEvaluation を返す。独立した識別子・ライフサイクルを持たないDomain Value Objectであり、PointAccount、サーバーClockで一度取得した evaluatedAt (Instant)、会員基盤から得た信頼済み memberCanRedeem を保持し、Domainの PointAccount.availableAt(evaluatedAt, memberCanRedeem) により利用可能数を評価する。独立Repository、永続化、QueryServiceは設けない。既存PointAccountRepositoryはPointAccountのみを取得する。
- ApplicationServiceは既存の対象・用途認可を行い、会員基盤の現在資格を口座行ロックの外で取得する。読取のみで状態更新・失効履歴の追記をしない。資格/依存/口座評価不能は503とし、利用可能0へ置換しない。認証・認可エラーや存在しない対象は既存契約のまま。仮会員など利用資格なし、ACTIVE以外は利用可能0。
- HTTPでは既存の平坦な応答を維持。保存値 balance(B)、reserved(R)、availablePrincipal(A)、realizedDebt(D)、state、version、currentEpoch（未付与null）、validityPeriods と、評価時刻 evaluatedAt・派生値 available を返す。Aは未記録失効の前は期限経過後も正になり得る。利用可能は資格ありかつACTIVEなら、期限切れはmax(0,B−A−R)、期限内はmax(0,B−R)。資格なし/非ACTIVEなら0。保存値を評価値で書き換えない。
- validThrough は現在世代の最終有効期限（JST業務日）を返し、期限切れ・閉鎖後も過去日を保持する。未付与のみnull。期限当日の終了まで有効。validityPeriods は世代順の全履歴（epoch、openedAt、lastEarnedOn、validThrough、closedAt）。closedAtは実閉鎖記録であり、期限経過だけでは生成しない。openedAtは世代最初の確定EARNのoccurred_atから復元（業務操作の口座版・sequence順の最初とMINの整合を確認）。0pt付与・作成日時・出荷時刻は代用しない。復元に必要な初回付与の欠落・矛盾、現在値の不整合は正常応答にしない。物理列追加不要。通常照会での履歴検査範囲は下記§2.3に従う。
- 実装前提：現JdbcPointAccountRepositoryの復元対応はACTIVE・予約なし・EARN/REVOKE/EXPIREの履歴に限る。UC01を実装する前に承認済みの予約および非ACTIVE口座状態を正しく復元できるよう整備する。真正な未対応状態を正常な利用可能0として返してはならない。
- 本人・許可スタッフ・許可EC M2Mの既存認可内で共通の口座属性を返す。予約個別明細（他チャネル含む）、内部予約/操作キー・ハッシュ、主体PIIは返さない。予約個別照会は既存UC04〜07の認可を維持。memberCanRedeemはサーバー内評価入力であり、要求項目に追加しない。

### UC04〜07 PointReservationのHTTP表現（#250・PO確認済み）

予約結果は認可された要求元EC自身の予約だけを返す。既存の `points` はDomain `PointReservation.amount`（保証した使用ポイント数r）、`status` は `PointReservation.state` に対応する。予約入力の `points` と解除Merge Patchの `status` に揃えた従来のHTTP名を維持し、Domain側の名称や状態遷移は変更しない。

同じ予約の業務属性 `protectedPrincipal`（実在する保護原資c、0〜points、HELD以外は0）、`reservedAt`（サーバーが確定した予約日時、以後不変）、`epoch`（予約が属する正の期限世代、以後不変）をUC04〜07の共通レスポンスで必須とする。新規予約時はc=rだが、後発のポイント取消等でcが減っても保証額rを変更しない。終端状態ではc=0。時刻・世代・保護原資は既存Domainの値をそのまま返し、クライアントの入力に追加しない。

`reservationKey` は主体・用途・外部操作キーの内部識別値のため例外として応答に含めない。生キー・ハッシュ・他チャネル／別会員／別試行の予約を返さず、既存の `ec.point.reserve` と用途・作成元・対象の照合をAPI側で維持する。口座照会、履歴、イベント、認可範囲、UC署名、物理ERD、DB、リクエスト契約は本変更では変更しない。未実装HTTP表現にのみ反映する。

### UC02/03/11 ポイント履歴のHTTP表現（#250・PO確認済み）

履歴の `PointTransaction` Domainは未実装。既存Domain `PointLedgerDelta` と承認済みERD `point_transactions`（永続化V2）を根拠に、本人・対象権限のあるスタッフが取得する共通履歴レスポンスへ `availablePrincipalDelta`（未予約原資Aの符号付き差分）、`realizedDebtDelta`（確定債務Dの符号付き差分）、`epoch`（該当期限世代、該当なしはnull）、`sequence`（同一業務操作内の正の順番、INTEGER）を必須項目として追加する候補。履歴行自身の `id` と所属 `memberId`、種別・保存済み差分/結果値・発生日時をそのまま返し、現在残高へ置換しない。`sequence` は注文イベントのorderSequenceや全体並び順ではない。

PO確認済み：既存 `operationRef`（必須1〜128文字）はその文字列契約の範囲内で標準UUIDに具体化し、同じ操作の複数履歴行を結び付ける外部向け不透明参照とし、内部の `operation_key` を直接返さない。DDL追加なしで同一操作の `sequence=1` の履歴ID（UUID）を不変の外部参照に用いる。全行で同じ `operationRef` とし、sequence=1行のみ自身のidと一致する。同一会員・同一操作の先頭行をフィルタ・ページング前に解決し、元行欠損・別会員等の不整合は内部障害として扱い、推測補完しない。先行するEXPIRE行がsequence=1の場合も、手動調整の実結果はADJUST行であり、調整APIのLocation/idを先頭行の参照で置換しない。実在する注文/返品/イベントの元取引参照が業務上必要なら、許可対象・用途・参照先を別途PO確認する（操作キー、入力hash、生キー、内部resultRef、別チャネルの取引IDは開示しない）。

`actorRef` と `reasonCode` は従来どおり監査情報の開示権限を持つスタッフにのみ必要時返す任意項目。本人向けには省略し、調整権限だけで監査詳細の閲覧権限を広げない。`PointLedgerDelta.principalChanges` は予約IDを含むため、既存の共通履歴には埋め込まない。予約原資の個別内訳の公開範囲は別途PO確認し、他チャネル/別会員/別予約のIDや内部予約キーを公開しない。EC M2Mには履歴APIの新規アクセスを与えず、承認済みUC04〜07の正確な予約APIと口座照会（別提案）を変更しない。入力・既存権限・UC署名・物理ERD/DDL・イベント・履歴検索順は変更しない。未実装HTTP表現にのみ適用する。

## 2. ERD（#145制約改訂候補）

物理表名は複数形snake_case、Domainクラスは単数形。複合PK/UNIQUEとNULL条件は図下の制約を正本とする。外部ID間の横断FKは作らない。

```mermaid
erDiagram
  point_accounts ||--o{ point_validity_periods : owns
  point_accounts ||--o{ point_reservations : holds
  point_accounts ||--o{ point_transactions : records
  point_transactions ||--o{ point_reservation_principal_changes : records
  point_reservations ||--o{ point_reservation_principal_changes : changes
  point_validity_periods ||--o{ point_reservations : protects
  point_accounts ||--o{ point_order_allocations : tracks
  point_accounts ||--o{ point_account_closures : closes
  point_accounts ||--o{ point_operations : deduplicates
  point_order_allocations ||--o{ point_return_allocations : source
  point_accounts {
    uuid member_id PK
    bigint balance
    bigint available_principal
    bigint realized_debt
    bigint reserved
    varchar(16) state
    bigint version
    bigint current_epoch
  }
  point_validity_periods {
    uuid member_id FK
    bigint epoch
    date last_earned_on
    date valid_through
    timestamptz closed_at
  }
  point_reservations {
    uuid id PK
    uuid member_id FK
    varchar(128) reservation_key UK
    uuid checkout_id
    uuid attempt_id
    uuid order_id
    bigint amount
    bigint protected_principal
    timestamptz reserved_at
    bigint epoch
    varchar(16) state
    bigint version
  }
  point_transactions {
    uuid id PK
    uuid member_id FK
    varchar(128) operation_key
    integer sequence
    varchar(32) kind
    bigint balance_delta
    bigint reserved_delta
    bigint available_principal_delta
    bigint realized_debt_delta
    bigint resulting_balance
    bigint resulting_reserved
    bigint epoch
    timestamptz occurred_at
    varchar(128) actor_ref
    varchar(64) reason
  }
  point_reservation_principal_changes {
    uuid transaction_id FK
    uuid reservation_id FK
    bigint principal_delta
    bigint resulting_principal
  }
  earn_rules {
    uuid id PK
    varchar(64) version_code UK
    bigint revision
    bigint unit_yen
    bigint points
    timestamptz effective_from
    timestamptz effective_to
    varchar(128) actor_ref
    varchar(64) reason
  }
  point_order_allocations {
    uuid id PK
    uuid member_id FK
    uuid order_id
    uuid shipment_id
    uuid source_line_id
    bigint quantity
    bigint used_points
    bigint earned_points
    bigint used_epoch
    varchar(200) earn_rule_version
  }
  point_return_allocations {
    uuid id PK
    uuid source_allocation_id FK
    uuid return_id
    bigint quantity
    bigint first_unit_ordinal
    bigint used_points_returned
    bigint earned_points_revoked
  }
  point_account_closures {
    uuid request_id PK
    uuid member_id FK
    varchar(16) state
    timestamptz updated_at
  }
  point_operations {
    varchar(128) operation_key PK
    uuid member_id FK
    varchar(32) kind
    varchar(200) business_key
    uuid order_id
    bigint order_sequence
    varchar(64) input_hash
    varchar(128) result_ref
    timestamptz completed_at
  }
```

制約・索引：
- 会員IDは他サービスID、DB横断FKなし。口座1件/会員、state ACTIVE/PREPARED/CLOSED。閉鎖した旧IDで再作成しない。reserved>=0、balanceは符号付き、available_principal(A)>=0、realized_debt(D)>=0、AとDが同時に正不可。行ロック下でB=A+Σc−D、R=Σr（HELDのみ）、0<=c<=r、履歴差分と照合する。state・current_epoch・versionを一貫更新。
- validityはPK(member_id,epoch)、closed_at nullable、open世代は口座ごと最大1件。口座 current_epoch は初期未付与NULL可。reservation amount(r)>0、protected_principal(c) 0〜amount、予約日時を固定し取消時のcの減額順序を決定、終端状態ではc=0、(member_id,epoch) FK、HELD/CONSUMED/RELEASED、order_id は未成立時NULL・成立後固定。Checkout/attemptとreservation keyを一意化、同一注文に複数HELD/CONSUMED禁止。
- transaction UNIQUE(operation_key,sequence)、追記のみ。結果値と差分・epoch、因果キー、理由/操作者を保存。INDEX(member_id,occurred_at,id)。epochなしの操作はNULL可。A/D差分を同一transactionへ、cの増減はpoint_reservation_principal_changes（PK transaction_id/reservation_id）に追記。全差分からB/R/A/D/cを再構成・同一口座制約を検証できることを維持し、更新時の現在値照合と必要時の全履歴監査を§2.3の責務に分ける。元の履歴・監査を更新しない。
- earn_rules有効時間帯非重複（排他制約/直列化）、unit_yen>0、points>=0。採用版は参照可能、不変。終了時刻設定以外に採用済み版を変更しない。
- 出荷元の使用/付与は非負、数量はイベント契約の正値、UNIQUE(shipment_id,source_line_id)、元版・旧世代を保存。送料対象外。返品 UNIQUE(return_id,source_allocation_id)、first_unit_ordinal は元明細で確定した未返品通番の先頭（1始まり）、quantity は今回連続して使用する通番件数。原行ロック下で先行金融イベント適用・同一returnId冪等性・通番範囲の重複/欠落不可・累計数量<=元Qを検証。使用/付与それぞれの元明細合計Pに対しF(k)=floor(P/Q)×k+min(k,P mod Q)、今回pt=F(k+n)−F(k)（k=既済数量、n=今回数量）をイベント値と照合し、全量で元配賦と一致させる。金額や税の再計算はECの責務。
- 操作キーと入力hashを保存し、同一キー別入力拒否。イベントIDは操作キーのnamespaceに区別、イベント種別/業務キーも一意（同じ内容の別IDは重複扱い、矛盾は隔離）。注文イベントはorder_id/order_sequenceを同一TXで記録し、イベントに限り組を一意化。注文内先行sequence未適用なら保留、同期操作は両値NULL。重要操作結果と履歴同一TX。PointAccountClosureはabort/commit競合を防ぎ、口座あたり未確定最大1件。履歴・注文割当は個人情報を保存しない。

### 2.1 型・長さ・識別子の契約（#131/#132）

| 値・列 | 型と制約 |
|---|---|
| member_id / request_id / 内部id / 内部参照FK | uuid（会員/退会依頼は正本基盤のUUID、内部参照は自身のUUID） |
| point_reservations.checkout_id / attempt_id / order_id | uuid（同期予約API/OpenAPIとEC実IDの契約）、order_idのみ成立前NULL可 |
| point_order_allocations.order_id / shipment_id / source_line_id、point_return_allocations.return_id、point_operations.order_id | uuid、イベントv1の正本参照。標準36字のwire表記を先に検証し、型付きUUIDで照合。同期操作のpoint_operations.order_idはNULL |
| point_operations.business_key / point_order_allocations.earn_rule_version | VARCHAR(200)、イベントv1の1〜200文字と一致。同期操作で使用しない値は従来のNULL条件を維持 |
| earn_rules.version_code | VARCHAR(64)、1〜64文字不変・UNIQUE。採用版は既存版コードと完全一致で照合、イベント側の幅200を理由に新規ルールコードを拡張しない |
| point_reservations.reservation_key / point_transactions.operation_key / point_operations.operation_key | VARCHAR(128)、操作参照はAPIの1〜128文字に収める。同期入力Idempotency-Keyは16〜128文字。主体/用途/外部キー・イベントIDのnamespaceを区別した内部操作識別値を生成する。連結で上限を超える場合も切り捨てず、衝突を検証できる定長ダイジェスト方式等で一意に扱う。同じ入力は同じ識別値、別入力は既存409/矛盾隔離を維持 |
| point_operations.input_hash | VARCHAR(64)、SHA-256小文字16進64桁CHECK。入力同一性判定用、raw payloadを保持しない |
| point_operations.result_ref | VARCHAR(128)、サーバー生成の結果参照・確定拒否識別値。既存の成功/確定拒否・依存不明の区別を維持し、本文・PIIを保存しない |
| actor_ref / reason | VARCHAR(128) / VARCHAR(64)、既存APIのactorRef・reasonCodeと同じ上限。不透明な検証済み主体参照と非PII理由コード。外部tokenや任意長の説明文を格納しない |
| state / kind | VARCHAR(16) / VARCHAR(32)＋CHECK。口座ACTIVE/PREPARED/CLOSED、予約HELD/CONSUMED/RELEASED、閉鎖PREPARED/COMMITTED/ABORTED、履歴はOpenAPIの9種別、操作種別は既存同期操作・イベント名称の許可値のみ |
| 金額・残高・数量・版 | bigint。直接のAPI/event値は既存上限9007199254740991、balance/差分は符号付き、その他の非負値・正値と調整非ゼロは契約通り。quantityとfirst_unit_ordinalはイベントv1の上限と固定通番を表現できるbigint。履歴内sequenceはinteger（同一操作内の順番）、注文sequenceはbigint。集約計算・累積・積でoverflowを検出し、既存不変条件のまま拒否 |
| 日時 | 有効期間/履歴/予約/閉鎖/完了時刻はtimestamptz、有効期限の業務日はdate。従来の有効期間終了・世代なし・未閉鎖等のNULL条件は維持 |

共有[event schema](events/order-event.v1.schema.json)と同期API、EC物理ERDのIDは[正本識別子契約](ORDER_EVENT_ID_CONTRACT.md)で統一する。memberId/orderId/checkoutId/eventId/pointReservationId/shipmentId/lineId/returnId/originalShipmentId/originalLineId等は標準36字（小文字ハイフン付き）を受信境界で検証し、表記揺れ・解析不能を補正せず隔離。注文順序・割当・元取引の参照は同じUUID型で照合する。新規の単独PKは原則v7、既存参照は再採番しない。イベントID namespace、イベント種別/業務キー、注文ID/sequenceの一意制約を併用し、別eventId/業務キーで同じ注文sequenceを重ねない。同内容の再送は既存の重複扱い、矛盾する内容は隔離。Kafka keyとorderIdを照合し、UUIDの大小をsequenceに代用しない。

予約ありのOrderAcceptedは正規会員UUID/checkoutId/予約ID/使用数を既存予約に照合し、未固定なら認証済み注文IDを初回固定する（既に固定済みなら一致必須）。予約なし0ptでも、信頼済みECからの最初の有効なOrderAcceptedで正規UUID、正本会員との対応、reservedPoints=0かつpointReservationId=null、初回sequence=1、重複/競合なしを満たせば、その注文の参照・受信済み順序を正当に初回記録する。予約生成や架空の会員口座生成はせず、0ptでの成立に予約・EC注文の事前存在確認を要求しない。ECへの逆照会は行わない。後続イベントだけで未知注文の初回参照を作らず、OrderAcceptedや先行sequenceが未適用なら保留、既存対象と矛盾または不正なら隔離する。既存予約の遅延OrderAccepted・取消との固定ID整合も従来どおり照合する。共有schemaは正本UUID形式を保証し、既存非UUID例はlegacy負例として保存。正本UUIDによるpoint/core共通fixtureと0pt初回成立例は[fixture一覧](events/fixtures/README.md)及び[正本識別子契約](ORDER_EVENT_ID_CONTRACT.md)に従う。静穏参照ecQuiescenceRefも既存APIの1〜128文字の不透明値として検証し、既存の用途限定EC静穏GETを維持する。予約・解除時の逆向きGETは追加しない。

Unicodeの文字数はOpenAPI/JSON SchemaとPostgreSQL UTF-8のVARCHAR/char_lengthに合わせてコードポイント数。JavaのString.length()や標準@SizeのUTF-16コード単位数をそのまま用いず、再利用可能なBean Validationのコードポイント長制約を適用。NUL/不正Unicodeを拒否し、識別値はtrim/大小文字変換・正規化・切捨てをしない。必須値の下限/NULL、許可値、数字等は別に検証。

### 2.2 Domain生成・復元・更新

PointAccount、PointReservation、PointTransaction、PointAccountClosure、EarnRuleと各Value Objectに適切な@NotNull/@Pattern/数値制約/@Validと上記長さ制約を適用。共通DomainValidatorはValidatorFactory/Validatorを再利用し、Spring非依存で初期化済みフィールドを明示検証。record compact constructorで暗黙代入前のthisを検証せず、明示canonical constructorで代入後に検証する等の方式を取る。HTTP、Consumer、Repository復元、更新経路で同一不変条件を検証し、nullable属性の意味を変えない。B/R/A/D/c、予約終端、期限世代、固定通番、元イベント照合、順序・一意性、退会静穏/閉鎖状態等の相関/状態条件を既存Domain/ロック/DB制約に維持し、単項目アノテーションで置き換えない。既存の422/409等へ安全に変換し、拒否値や生キー・PIIを例外/ログに出さない。復元不正は内部整合性障害として扱う。

#145は先に設計POレビュー、業務実装Issueへ引継ぎ。既存業務表がある場合は既存値検査・切捨てなし・適用済みmigrationの書換えなしの前方migration。直接生成/復元/更新、Unicode補助文字/結合文字と境界+1、UUIDと外部参照の区別、金額/数量/通番の境界とoverflow、実DB制約、同一キー別入力/イベント順序/重複、0ptの正常な初回OrderAccepted→初回付与、遅延・未知注文の保留/矛盾隔離、UUID大文字表現の業務隔離、同eventId異payloadの隔離、予約解除と消費や閉鎖prepareとの競合を独立/公式/CI/Harnessで検証する。共有イベントschema/HTTPのUUID表記は#155に揃える。HTTPパス/フィールド/金額型、ポイントの業務判断/静穏契約は変更しない。

### 2.3 口座復元と履歴整合性の検査責務（#86 / #316 / #332、PO方針確認済み）

[#332 PO確認](https://github.com/netakiryosuke/retail-commerce-platform/pull/332#discussion_r5117061504) に従い、口座照会の度に全履歴を読み込んでDomainの付与・取消・予約を再実行する方式は採用しない。現在状態と履歴は既存の一貫した正本データであり、用途に応じて以下の責務を分離する。UC署名・ERD・DDL・HTTP/認可を変更しない。

| 時点 | 責務 |
| --- | --- |
| 通常のRepository読取（`findById`） | 同じ読み取りスナップショットで口座の保存値B/R/A/D/state/version/currentEpoch、全期限世代、同一口座の予約の保存属性を取得し、PointAccount/PointReservation/PointValidityPeriodへ直接マッピング。履歴から必要なのは世代初回確定EARNのoccurred_at（openedAt）の導出とその根拠の照合のみ。既存Domain constructorがB=A+Σc−D、R=Σr、予約所属・時刻・状態・一意性、世代連続/現世代、非負・上限等を検証する。存在しない口座は既存Optional.emptyのまま。段階実装の対応範囲では保存状態・版付き操作/履歴種別の存在確認で未対応を拒否する（状態を変更しない既存口座なし0pt記録等は従来どおり）。全履歴の再生・正常値への補正・書込は行わない。 |
| 更新開始（`findByIdForUpdate` の口座行ロック下） | 同じ口座の現在状態を取得し、永続履歴のB/R/A/D差分の累計、予約ごとのcの差分/結果値、対象会員、操作の前後版とsequence/欠落・重複、期限のEARN/EXPIRE記録との整合を現在値と照合する。単に口座の計算式だけで、履歴欠損や他会員の差分混入を許容しない。既知の不整合・未対応移動は安全な内部例外として拒否し、更新・成功記録を確定しない。照合は対象口座に限定したSQL集約・因果順等を利用し、通常照会とは分離する。 |
| 更新確定（既存ApplicationServiceのTXとRepository） | Domainの次状態とPointMutation/台帳の全差分、予約/期限状態、操作/版・冪等キー等を検証し、行ロック/楽観版条件の下で履歴・現在値を同一TXに保存する。保存結果と期待状態が一致することを確認し、途中失敗は全rollback。既存の書込制約を弱めない。 |
| 必要時の監査・障害調査 | 同一口座を一貫したスナップショットで全履歴の因果順（口座版・operation内sequence）から検証し、過去各時点のB/R/A/D/c、版・操作形状、予約原資の配賦順、世代履歴、同一口座制約と現在値を照合する。過去の誤配賦のように現在値の累計だけでは判別不能な破損も検出する。システムの通常応答を生成するための毎回の再実行ではない。結果不一致を警告/障害として扱い、履歴の書換え・正常値推測・自動補正は禁止。監査の実装、起動方法・権限は別sliceで明確化し、未実装の監査を実行済みとは扱わない。 |

通常照会で既存Domainの不変条件・openedAtの根拠が満たされる一方、過去履歴だけの破損がある場合、照会すべてで全履歴の健全性を保証する仕様ではない。この破損は更新時の整合性照合または必要時監査で拒否/検出する。外部資格や現在値の評価不能は従来どおり503であり利用可能0とは区別する。現在実装の対応範囲は段階的に拡張し、追加sliceではACTIVE・未固定注文のHELD予約、EARN/REVOKE/EXPIRE/RESERVEを対象にする。閉鎖・拘束注文・終端予約等の未対応状態/移動を推測して正常口座に変換しない。最終UC01公開前に承認済みの全対象状態を正しく復元できることを確認する。

試験では旧来の正常な付与/取消/期限・版、予約保護原資/未記録失効の直接復元を維持し、現在値不整合・初回EARN欠損/矛盾の通常照会拒否、履歴差分欠損・版/順序・他会員原資混入・期限履歴の更新ロック時拒否を確認する。現在値に現れない過去配賦の誤りは必要時監査で検出する試験をその実装sliceに移す。既存の不正履歴ケースを単に削除/期待成功へ変更せず、責務の移動先で同様の拒否/検出を検証する。監査へ移す既存検査の移動先が未実装の間は更新ロック時の既存検査を残し、監査への移動とその実テストを同一sliceで行う。未対応状態の正常値偽装、履歴検査の無断撤去、監査履歴の上書きは禁止する。

## 3. API定義（private Spring API）

同一業務リソースを役割で分割しない。各Method Security、issuer/audience/client/role/scopeと対象所有者、退会/期限/用途を検証。GET検索は0始まりpage,size最大100、履歴は日時/ID安定順。POSTリソース生成は201/Location、PATCHはJSON Merge Patch、状態遷移と入力を排他にする。Idempotency-Keyはmutation必須（再送同じキー・別内容409）、役割/対象による403、状態/冪等競合409、業務拒否422、依存照合不能503、未登録404。HTTPのIDはUUID、日時ISO8601、ポイントは整数。ブラウザ経由BFFとM2Mで権限を分離し、開放的な増減APIを設けない。

| UC | Method/path | 対象・入力 | 成功 |
|---|---|---|---|
| 01 | GET /point-accounts/{memberId} | 本人/スタッフ/許可EC M2M。仮会員は利用可能0 | 200 PointAccountEvaluation（口座属性/評価時刻/利用可能/期限履歴） |
| 02 | GET /point-transactions?memberId=…&page=0&size=20 | 本人/スタッフの履歴検索（from,to,kind任意） | 200 Page<PointTransaction> |
| 04 | POST /point-reservations | EC M2M、memberId/checkoutId/attemptId/points | 201 PointReservation、Location |
| 05 | GET /point-reservations?checkoutId=…&attemptId=… | EC M2M、両条件必須（応答喪失時、最大1件） | 200 PointReservation一覧 |
| 06 | GET /point-reservations/{reservationId} | EC M2M | 200 PointReservation |
| 07 | PATCH /point-reservations/{reservationId} | EC M2M、status=RELEASED、reason、orderId（注文前補償は省略） | 200 PointReservation |
| 16 | GET /point-earn-rules?effectiveAt=…&page=0&size=20 | EC M2MはeffectiveAt必須・適用版1件、スタッフは通常検索 | 200 Page<EarnRule> |
| 17 | GET /point-earn-rules/{ruleId} | スタッフ管理権限 | 200 EarnRule |
| 18 | POST /point-earn-rules | スタッフ管理権限、適用期間・100円1pt等・変更理由 | 201 EarnRule |
| 19 | PATCH /point-earn-rules/{ruleId} | スタッフ管理権限、将来版のみ。If-Match | 200 EarnRule |
| 11 | POST /point-transactions | スタッフ調整専用権限＋MFA、memberId,delta,kind,reasonCode。手動調整の種別だけ許可 | 201 PointTransaction（監査・残高）、Location |
| 03 | GET /point-transactions/{transactionId} | 本人/対象権限あるスタッフ。Location解決・単一履歴 | 200 PointTransaction |
| 12 | POST /point-account-closures | 会員M2M、requestId,memberId,EC静穏参照 | 201 PointAccountClosure（PREPARED） |
| 13 | GET /point-account-closures/{requestId} | 会員M2M | 200 PointAccountClosure |
| 14/15 | PATCH /point-account-closures/{requestId} | 会員M2M、status=COMMITTED/ABORTEDの許可遷移のみ | 200 PointAccountClosure |

予約解除と消費は口座ロックと予約状態比較で一方だけ。業務判断は要求元ECの永続的な購入受付/非成立・取消決定（EC自身の短いTXで確定・成立と補償を排他）を、用途限定M2Mの認証済み予約/解除命令として信頼する。ポイント側からECへの予約・解放判断照会は行わない。ポイントは新規予約時の最新会員資格、口座・残高/期限・同一試行/作成元・固定使用数、解放時の予約状態・作成元・既知注文IDを自身のTXで検証し、通知未到達だけで解放しない。ECは元予約操作キーで結果不明を解消し、同じキーの成功または確定業務拒否を口座TX内で永続化（既存結果は現在資格とは別に再取得・反転不可、依存不明は確定拒否にしない）。ECから同一キーの遅延再送で未実行だった予約が成立しても、非成立の場合ECが同じ予約を解除・確定まで受付維持。ポイント側のスコープは予約作成元に限定し、他チャネル/別予約に流用させない。CHECKOUT_COMPENSATIONは注文ID未固定のHELDのみ、既にorderId固定なら拒否。ORDER_CANCELLEDはECが確定済みOrder取消として正規orderIdを指定し、既知orderIdがあれば一致必須。OrderAcceptedがまだ未処理なら同じ予約のorderIdを認証済み取消命令で不変に固定したうえ解放し、後から届くOrderAcceptedは同じ予約/会員/checkout/ptとorderIdを照合して受信順序を記録するだけ（予約復活なし、別IDは隔離）。UC20のOrderAcceptedで正規reservationId/memberId/checkoutId/使用ptを照合しorderId固定。同一eventId/業務キーの再送no-op、矛盾隔離、業務キーと注文sequenceを同一TX。0pt成立も受信済み順序。先行イベント未適用の後続出荷/取消/返品は保留、順序を飛ばさない。GET予約検索は二つの一意条件で照会するため最大1件、通常の履歴コレクション検索とは区別。予約の同じキーで再送も可能。付与ruleは開始含む/終了含まない、直前OPENを同一TXで閉じ未来版を登録。採用済み版を遡及変更しない。EarnRuleの安定ID/一意versionCodeを採用版としてイベントで扱い、未来版の楽観revisionは別値。支払/付与額の計算は#17業務、イベント契約は#19。非同期Consumerからイベント型に応じたupdateFromを呼び、HTTP経由の任意増減/出荷偽装経路は設けない。PointAccount残高・監査・有効期限・申請状態を同一TXで守る。

