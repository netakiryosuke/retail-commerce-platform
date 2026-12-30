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
  K --> U08 & U09 & U10
  A --> U01 & U02 & U03 & U11
  M --> U12 & U13 & U14 & U15
  R --> U16 & U17 & U18 & U19
```

PointAccount集約に予約・履歴・期限世代・調整・退会精算の不変条件を凝集する。UCは原則として利用者の目的とApplicationServiceの公開業務メソッドを一対一に対応させ、照会・検索・解除など目的が違う操作を一つにまとめない。同じ業務操作を複数Actorが実行する場合は、同じUCを参照し権限だけを区別する。操作毎にApplicationServiceクラスを分けず、口座のロック/一貫性を共通化する。別AggregateのEarnRuleだけ別クラス。イベントConsumer/ControllerはInfrastructure/Presentationの入口でApplicationServiceを呼ぶ。FatServiceの問題が実際に出た場合だけ分割検討。ApplicationServiceはMethod Security、認証済主体はSecurityContextから取得しController引数にActor/MemberViewを設けない。保有残高・利用資格は会員基盤の最新 GET /member-eligibilities/{memberId} と整合し、会員資格自体をポイント側で独断しない。会員退会prepareと購入受付制御を用いる。生token/PIIをDomain・ログへ入れない。

| UC | ApplicationService / Javaメソッド署名案 | 責務 |
|---|---|---|
| 01 | PointAccountApplicationService / PointAccount lookup(MemberId memberId) | 本人/スタッフ/許可EC M2Mの対象権限。期限評価、残高・予約・利用可能。GETは履歴へ失効を追記せず現在有効額を計算、次回変更時に実失効記録 |
| 02 | 同上 / Page<PointTransaction> searchTransactions(MemberId memberId, Instant from, Instant to, PointTransactionKind kind, Pageable pageable) | 本人/担当者のみ、認可範囲・安定順ページング |
| 03 | 同上 / PointTransaction lookupTransaction(PointTransactionId id) | 本人/担当者のみ、単一履歴の対象認可・Location解決 |
| 04 | 同上 / PointReservation reserve(MemberId memberId, CheckoutId checkoutId, AttemptId attemptId, long points, IdempotencyKey key) | EC M2M、最新本会員資格・購入受付・残高/期限/同一キー、口座ロック |
| 05 | 同上 / List<PointReservation> searchReservations(CheckoutId checkoutId, AttemptId attemptId) | EC M2M、応答喪失時に一意なcheckout/attemptで検索 |
| 06 | 同上 / PointReservation lookupReservation(ReservationId id) | EC M2M、予約IDから確定状態を照会 |
| 07 | 同上 / PointReservation release(ReservationId id, ReleaseReason reason, Optional<OrderId> orderId, IdempotencyKey key) | EC M2M、成立/非成立時の補償競合、同一業務キー |
| 08 | 同上 / void updateFrom(ShipmentEvent event) | Consumer専用、受信認証/イベント検証・元業務キー・予約消費/付与を同一TX |
| 09 | 同上 / void updateFrom(CancellationEvent event) | Consumer専用、受信認証/イベント検証・元業務キー・予約解放を同一TX |
| 10 | 同上 / void updateFrom(ReturnEvent event) | Consumer専用、受信認証/イベント検証・元業務キー・元配賦/数量照合と返還/取消を同一TX |
| 11 | 同上 / PointTransaction adjust(MemberId memberId, long delta, AdjustmentKind kind, String reasonCode, IdempotencyKey key) | 従業員専用調整権限/MFA、監査/状態/期限。不正な任意残高書換えなし |
| 12 | 同上 / PointAccountClosure prepareClosure(WithdrawalRequestId id, MemberId memberId, EcQuiescenceReference reference, IdempotencyKey key) | 会員基盤M2M、正規requestId、EC取引静穏確認、口座準備 |
| 13 | 同上 / PointAccountClosure lookupClosure(WithdrawalRequestId id) | 会員基盤M2M、正規requestIdの進捗・結果照会 |
| 14 | 同上 / PointAccountClosure commitClosure(WithdrawalRequestId id, IdempotencyKey key) | 会員基盤M2M、正規requestId・閉鎖・精算・再送 |
| 15 | 同上 / PointAccountClosure abortClosure(WithdrawalRequestId id, IdempotencyKey key) | 会員基盤M2M、正規requestId・退会未確定の準備取消・再送。別基盤の準備不成立等で会員側が退会を中止した場合にPREPARED→ACTIVEへ戻す。COMMITTED後の再開・タイムアウトによる自動取消は不可 |
| 16 | EarnRuleApplicationService / Page<EarnRule> search(Instant effectiveAt, Pageable pageable) | EC M2Mの有効版選択、管理者の通常検索、安定順ページング |
| 17 | 同上 / EarnRule lookup(EarnRuleId id) | スタッフ管理権限、単一版の照会 |
| 18 | 同上 / EarnRule register(EarnRule rule, IdempotencyKey key) | スタッフ管理権限、永続版の重複禁止・有効期間 |
| 19 | 同上 / EarnRule updateFuture(EarnRule rule, long expectedVersion, IdempotencyKey key) | スタッフ管理権限、将来版のみ・採用版不変 |

HTTP操作とUCは必ずしも一対一ではない。退会処理のCOMMITTED/ABORTED更新は同一PATCHで受け付け、入力状態からUC14/UC15のメソッドを選択する。UC08〜10はイベント経由のためHTTP API一覧に載らない。ポイント口座の更新元であるイベントを引数とする updateFrom のオーバーロードとし、各イベント型の業務目的と副作用はUCで区別する（出荷は消費・付与、取消は予約解放のみ、返品は返還・付与取消）。

口座閉鎖準備（UC12）でポイント口座の新規利用を止め、他基盤の条件も成立したら確定（UC14）で精算・閉鎖する。会員基盤が退会を中止する場合のみ未確定の準備を取り消す（UC15）。通信断で結果が不明な場合は照会（UC13）で確認し、確定済み退会を取り消すことはない。顧客の退会後の復活機能ではなく、退会処理の整合性を保つM2M業務操作である。PointAccountClosure（ポイント口座閉鎖処理）はHTTP DTOではなく、会員基盤からの依頼と確定/取消までの状態を保持するDomainエンティティ。requestIdは会員基盤の退会受付IDを使用する。通常の有効期限失効とは別の業務。

ApplicationService・RepositoryはDomain（PointAccount/PointReservation/PointTransaction/EarnRule/PointAccountClosure）と意味ある値を返す。ControllerはHTTP Request/Response変換、普通のオーバーフェッチはBFF、履歴の操作者/監査詳細は認可されたスタッフのみ。外部資格照合・EC静穏照合はポイントDBロック外、同一口座の状態/版、予約、履歴、冪等記録は同一TXで検証・更新。参照は利用可能額の状態評価のみ、期限到来後の次回状態変更時に失効履歴を同じロック下で永続化。操作途中の別基盤障害を成功扱いしない。

## 2. ERD（物理候補）

```mermaid
erDiagram
  POINT_ACCOUNT ||--o{ POINT_VALIDITY_PERIOD : owns
  POINT_ACCOUNT ||--o{ POINT_RESERVATION : holds
  POINT_ACCOUNT ||--o{ POINT_TRANSACTION : records
  POINT_VALIDITY_PERIOD ||--o{ POINT_RESERVATION : protects
  POINT_ACCOUNT ||--o{ POINT_ORDER_ALLOCATION : tracks
  POINT_ACCOUNT ||--o{ POINT_ACCOUNT_CLOSURE : closes
  POINT_ACCOUNT ||--o{ POINT_OPERATION : deduplicates
  POINT_ORDER_ALLOCATION ||--o{ POINT_RETURN_ALLOCATION : source
  POINT_ACCOUNT {
    uuid member_id PK
    bigint balance
    bigint reserved
    text state
    bigint version
    bigint current_epoch
  }
  POINT_VALIDITY_PERIOD {
    uuid member_id FK
    bigint epoch
    date last_earned_on
    date valid_through
    timestamptz closed_at
  }
  POINT_RESERVATION {
    uuid id PK
    uuid member_id FK
    text reservation_key UK
    text checkout_id
    text attempt_id
    text order_id
    bigint amount
    bigint epoch
    text state
    bigint version
  }
  POINT_TRANSACTION {
    uuid id PK
    uuid member_id FK
    text operation_key
    int sequence
    text kind
    bigint balance_delta
    bigint reserved_delta
    bigint resulting_balance
    bigint resulting_reserved
    bigint epoch
    timestamptz occurred_at
    text actor_ref
    text reason
  }
  EARN_RULE {
    uuid id PK
    text version_code UK
    bigint revision
    bigint unit_yen
    bigint points
    timestamptz effective_from
    timestamptz effective_to
    text actor_ref
    text reason
  }
  POINT_ORDER_ALLOCATION {
    uuid id PK
    uuid member_id FK
    text order_id
    text shipment_id
    text source_line_id
    int quantity
    bigint used_points
    bigint earned_points
    bigint used_epoch
    text earn_rule_version
  }
  POINT_RETURN_ALLOCATION {
    uuid id PK
    uuid source_allocation_id FK
    text return_id
    int quantity
    bigint used_points_returned
    bigint earned_points_revoked
  }
  POINT_ACCOUNT_CLOSURE {
    uuid request_id PK
    uuid member_id FK
    text state
    timestamptz updated_at
  }
  POINT_OPERATION {
    text operation_key PK
    uuid member_id FK
    text kind
    text business_key
    text input_hash
    text result_ref
    timestamptz completed_at
  }
```

制約・索引：
- 会員IDは他サービスID、DB横断FKなし。口座1件/会員、state ACTIVE/PREPARED/CLOSED。閉鎖した旧IDで再作成しない。reserved>=0、balanceは符号付き。行ロック下で予約合計・履歴差分と照合。state・current_epoch・versionを一貫更新。
- validityはPK(member_id,epoch)、closed_at nullable、open世代は口座ごと最大1件。口座 current_epoch は初期未付与NULL可。reservation amount>0、(member_id,epoch) FK、HELD/CONSUMED/RELEASED、order_id は未成立時NULL・成立後固定。Checkout/attemptとreservation keyを一意化、同一注文に複数HELD/CONSUMED禁止。
- transaction UNIQUE(operation_key,sequence)、追記のみ。結果値と差分・epoch、因果キー、理由/操作者を保存。INDEX(member_id,occurred_at,id)。epochなしの操作はNULL可。元の履歴・監査を更新しない。
- EARN_RULE有効時間帯非重複（排他制約/直列化）、unit_yen>0、points>=0。採用版は参照可能、不変。終了時刻設定以外に採用済み版を変更しない。
- 出荷元の使用/付与・数量は非負、UNIQUE(shipment_id,source_line_id)、元版・旧世代を保存。送料対象外。返品 UNIQUE(return_id,source_allocation_id)、返品の累積数量/ptが元値内か原行ロックで検証。金額や税の再計算はECの責務。
- 操作キーと入力hashを保存し、同一キー別入力拒否。イベントIDは操作キーのnamespaceに区別、イベント種別/業務キーも一意（同じ内容の別IDは重複扱い、矛盾は隔離）。重要操作結果と履歴同一TX。PointAccountClosureはabort/commit競合を防ぎ、口座あたり未確定最大1件。履歴・注文割当は個人情報を保存しない。

## 3. API定義（private Spring API）

同一業務リソースを役割で分割しない。各Method Security、issuer/audience/client/role/scopeと対象所有者、退会/期限/用途を検証。GET検索は0始まりpage,size最大100、履歴は日時/ID安定順。POSTリソース生成は201/Location、PATCHはJSON Merge Patch、状態遷移と入力を排他にする。Idempotency-Keyはmutation必須（再送同じキー・別内容409）、役割/対象による403、状態/冪等競合409、業務拒否422、依存照合不能503、未登録404。IDはUUID、日時ISO8601、ポイントは整数。ブラウザ経由BFFとM2Mで権限を分離し、開放的な増減APIを設けない。

| UC | Method/path | 対象・入力 | 成功 |
|---|---|---|---|
| 01 | GET /point-accounts/{memberId} | 本人/スタッフ/許可EC M2M。仮会員は利用可能0 | 200 PointAccount（残高/予約/利用可能/期限/状態） |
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

予約解除と消費は口座ロックと予約状態比較で一方だけ。EC側の成立/取消/補償の永続業務状態を照合し、成立済みのOrderが未成立補償で解除されない。#19 order eventでOrderAcceptedを予約に結び付け、順序逆転/リトライで状態を復活させない。GET予約検索は二つの一意条件で照会するため最大1件、通常の履歴コレクション検索とは区別。予約の同じキーで再送も可能。付与ruleは開始含む/終了含まない、直前OPENを同一TXで閉じ未来版を登録。採用済み版を遡及変更しない。EarnRuleの安定ID/一意versionCodeを採用版としてイベントで扱い、未来版の楽観revisionは別値。支払/付与額の計算は#17業務、イベント契約は#19。非同期Consumerからイベント型に応じたupdateFromを呼び、HTTP経由の任意増減/出荷偽装経路は設けない。PointAccount残高・監査・有効期限・申請状態を同一TXで守る。

