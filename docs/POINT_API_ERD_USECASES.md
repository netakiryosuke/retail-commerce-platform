# ポイント基盤 API・ERD・ユースケース（詳細設計候補）

[基本業務・金額規則](POINT_LIFECYCLE.md) を変更せず、実装契約に具体化。#17 のレビュー対象。イベントは #19 の注文イベント契約を利用する。会員本人と従業員の画面は既存BFF、EC・会員間はM2M、ブラウザからSpring直接通信なし。

## 1. ユースケースとアプリケーション層

```mermaid
flowchart LR
  C["顧客（仮/本会員）"] --> U1(["UC01 残高照会"])
  C --> U2(["UC02 履歴照会"])
  E["EC backend"] --> U3(["UC03 使用予約"])
  E --> U4(["UC04 予約照会・解除"])
  E --> U5(["UC05 付与ルール取得"])
  K["EC order event Consumer"] --> U6(["UC06 出荷で消費・付与"])
  K --> U7(["UC07 取消で解放"])
  K --> U8(["UC08 返品で返還・取消"])
  A["会員管理スタッフ"] --> U9(["UC09 会員別照会"])
  A --> U10(["UC10 調整"])
  R["付与率管理者"] --> U11(["UC11 付与ルールの閲覧・版作成"])
  M["会員基盤"] --> U12(["UC12 退会準備・確定・取消・照会"])
```

| UC | ApplicationService（署名案） | 責務 |
|---|---|---|
| 01/02/09 | PointAccountService.getOwn(AuthenticatedIdentity actor): PointBalance / listOwnHistory(AuthenticatedIdentity actor, PointHistoryCriteria criteria): Page<PointTransaction> / getForStaff(StaffIdentity actor, MemberId id): PointBalance / listForStaff(StaffIdentity actor, MemberId id, PointHistoryCriteria criteria): Page<PointTransaction> | 本人/担当者アクセス検証、期限評価、残高/履歴。問い合わせ対象の会員資格は会員基盤に確認 |
| 03/04 | PointReservationService.reserve(MachineIdentity caller, ReservePointsCommand command): ReservationResult / get(MachineIdentity caller, ReservationKey key): PointReservation / release(MachineIdentity caller, ReservationKey key, ReleasePointsCommand command): PointReservation | 資格・受付確認、残高/期限/予約、補償の冪等性 |
| 05/11 | EarnRuleService.getEffective(MachineIdentity actor, Instant time): EarnRule / listForStaff(StaffIdentity actor, EarnRuleCriteria criteria): Page<EarnRule> / registerVersion(StaffIdentity actor, RegisterEarnRuleCommand command): EarnRule | 有効版、重複有効期間の禁止、版不変・監査 |
| 06/07/08 | PointOrderEventService.applyShipment(ShipmentEvent event): EventApplyResult / applyCancellation(CancellationEvent event): EventApplyResult / applyReturn(ReturnEvent event): EventApplyResult | イベント元・業務キー・元明細配賦/数量照合、消費/付与/返還/取消 |
| 10 | PointAdjustmentService.adjust(StaffIdentity actor, MemberId id, AdjustPointsCommand command): PointTransaction | 操作区分、理由、資格、期限、監査、冪等性 |
| 12 | PointWithdrawalService.prepare(MachineIdentity actor, PrepareWithdrawalCommand command): WithdrawalResult / commit(MachineIdentity actor, WithdrawalRequestId id): WithdrawalResult / abort(MachineIdentity actor, WithdrawalRequestId id): WithdrawalResult / get(MachineIdentity actor, WithdrawalRequestId id): WithdrawalResult | EC取引静穏確認、閉鎖・精算・復旧、同じrequestId |
 
上記のクラス粒度は主語ごとのユースケース・TX境界を基準とする。Controller/ConsumerからApplicationServiceへ。外部通信はApplication Port。Domainモデルは残高の不変条件、予約遷移、世代、付与ルール、配賦整合を担う。Repository interfaceはDomain集約を扱い、永続化詳細/DB DTOを漏らさない。読み取りもDomain/Repository経由。資格の外部照会はDBロック外、同時退会は会員/EC受付制御・口座のprepare状態と正規requestで排他。残高更新、履歴、冪等記録は一TX。

## 2. ERD（物理候補）

```mermaid
erDiagram
  POINT_ACCOUNT ||--o{ POINT_VALIDITY_PERIOD : owns
  POINT_ACCOUNT ||--o{ POINT_RESERVATION : holds
  POINT_ACCOUNT ||--o{ POINT_TRANSACTION : records
  POINT_VALIDITY_PERIOD ||--o{ POINT_RESERVATION : protects
  POINT_ACCOUNT ||--o{ POINT_ORDER_ALLOCATION : tracks
  POINT_ACCOUNT ||--o{ POINT_WITHDRAWAL : closes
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
    text version PK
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
  POINT_WITHDRAWAL {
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
- 操作キーと入力hashを保存し、同一キー別入力拒否。イベントIDは操作キーのnamespaceに区別、イベント種別/業務キーも一意（同じ内容の別IDは重複扱い、矛盾は隔離）。重要操作結果と履歴同一TX。withdrawal requestはrollback/commit競合を防ぎ、口座あたり未確定最大1件。履歴・注文割当は個人情報を保存しない。

## 3. API定義候補（private Spring API）

HTTP payloadは JSON、ポイント整数、UUID/ISO8601。外部APIには安定したerror code・correlationId、共通400入力不正、401認証、403ロール/用途不許可、404存在なし/対象非公開、409状態競合/同一キー別入力、422業務拒否、429制限、503依存不通。APIから任意のuserIdや業務金額を信頼しない。MutationにはIdempotency-Key必須、決済結果不明の場合は同じキーの照会/再送だけ。安全なScopeとaudienceを明確化。

| UC | Method + path | 入力→出力 | 認可 |
|---|---|---|---|
| 01 | GET /me/points | → balance, reserved, available, validThrough, state | customer本人、仮会員available=0 |
| 02 | GET /me/points/history | page,size,from,to→履歴page（種別/日時/増減、結果残高、業務参照） | customer本人 |
| 03 | POST /internal/point-reservations | memberId,checkoutId,attemptId,amount→201 reservation（同一キー200） | EC M2M、購入受付/本会員資格、利用不足422 |
| 04 | GET /internal/point-reservations/{key} | key→予約ID/状態/額/Order参照 | EC M2M |
| 04 | POST /internal/point-reservations/{key}/release | reason,checkoutId,orderId任意→200結果 | EC M2M、成立済/消費との競合409 |
| 05 | GET /internal/earn-rules/effective?at=... | 時刻→version,unitYen,points,effectiveFrom,effectiveTo | EC M2M |
| 09 | GET /admin/members/{memberId}/points | →残高/予約/期限/状態 | staff points.read |
| 09 | GET /admin/members/{memberId}/points/history | page,size,from,to→履歴page | staff points.read |
| 10 | POST /admin/members/{memberId}/points/adjustments | signedAmount,kind,reason,元取引必要時→201履歴/残高 | staff points.adjust、MFA、監査 |
| 11 | GET /admin/earn-rules | page,size→rules | staff points.rule.read |
| 11 | POST /admin/earn-rules | version,unitYen,points,effectiveFrom,effectiveTo,reason→201 | staff points.rule.write、重複409 |
| 12 | POST /internal/point-withdrawals | requestId,memberId,EC静穏確認参照→200/201状態 | member M2Mのみ |
| 12 | GET /internal/point-withdrawals/{requestId} | →状態 | member M2M |
| 12 | POST /internal/point-withdrawals/{requestId}/commit | →200状態 | member M2M、別request競合409 |
| 12 | POST /internal/point-withdrawals/{requestId}/abort | →200状態 | member M2M、確定後409 |

上記のHTTP形式は候補。イベント処理3種はKafka受口（#19）であり汎用HTTP増減を提供しない。スタッフ監査を顧客APIから返さない。会員情報/PIIはポイントDBに持たず、注文・履歴は業務参照のみ。実装前レビュー時にOpenAPI 3.1詳細、明示された相互M2M契約、ロック/失効式・エラー/履歴fixtureを整合確認する。
