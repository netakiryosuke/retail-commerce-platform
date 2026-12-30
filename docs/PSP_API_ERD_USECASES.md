# 模擬PSP 詳細設計候補：API・ERD・ユースケース

[Issue #119](https://github.com/netakiryosuke/retail-commerce-platform/issues/119) ／ [#16 決済](ORDER_PAYMENT_SHIPMENT.md) ／ [API定義一覧](api/psp/README.md) ／ [OpenAPI](api/psp.openapi.json)

#18の返品業務合意と整合し、同Issueの正式承認後に業務実装開始。外部決済代行会社を模する独立mock-psp。実カード・実カード番号・CVC・実課金・カード会社通信は一切対象外。現実のPSPの採用時はEC側のApplication Portに対応する別アダプタを実装する。ECは注文・顧客ID・請求額の正本、PSPは支払手段トークン、外部オーソリ・取消・capture・返金結果の正本。会員・EC・PSP間DB横断参照なし。ポイントは商品値引でありPSPの支払い手段でない、EC請求額が0ならPSP操作なし。

## 1. ユースケース・ApplicationService

```mermaid
flowchart LR
  E["EC backend / PaymentGateway adapter"]
  subgraph PSP["模擬PSP"]
    subgraph C["顧客支払手段 / PaymentCustomerApplicationService"]
      U01(["UC01 PSP顧客登録"])
      U02(["UC02 PSP顧客参照検索"])
      U03(["UC03 PSP顧客照会"])
      U04(["UC04 模擬支払手段登録"])
      U05(["UC05 支払手段検索"])
      U06(["UC06 支払手段照会"])
      U07(["UC07 支払手段無効化"])
      U19(["UC19 模擬カード確認発行"])
      U20(["UC20 模擬カード確認状態照会"])
    end
    subgraph A["オーソリ / AuthorizationApplicationService"]
      U08(["UC08 オーソリ要求"])
      U09(["UC09 オーソリ結果検索"])
      U10(["UC10 オーソリ結果照会"])
      U11(["UC11 オーソリ取消"])
      U12(["UC12 取消結果照会"])
      U13(["UC13 売上確定"])
      U14(["UC14 売上確定結果検索"])
      U15(["UC15 売上確定結果照会"])
    end
    subgraph R["返金 / RefundApplicationService"]
      U16(["UC16 全一部返金"])
      U17(["UC17 返金結果検索"])
      U18(["UC18 返金結果照会"])
    end
  end
  E --> U01 & U02 & U03 & U04 & U05 & U06 & U07 & U19 & U20
  E --> U08 & U09 & U10 & U11 & U12 & U13 & U14 & U15
  E --> U16 & U17 & U18
```

各UCと公開業務メソッドを原則一対一。PaymentCustomer集約がPaymentMethodを所有。Authorization集約はオーソリ・取消・captureの排他、Refundは別の元Captureに対する返金取引（元capture行ロックで累積額を守る）。DomainモデルにJWT、ECのOrderやカード秘密を持たせない。ApplicationServiceはMethod Security、認証済みSecurityContextからmerchant/clientを取得し、その商店に属するリソース/操作に限定する。顧客本人の認証・所有者判断はEC/BFF責務、PSPにEC会員個人情報を渡さない。ECはPaymentGateway等のApplication Portで契約を抽象化、HTTPやPSPの具体状態はInfrastructureアダプターでECの決済結果へ変換。PSPの状態/識別子はECの注文状態そのものではない。

| UC | ApplicationService / Java署名案 | 責務 |
|---|---|---|
| 01 | PaymentCustomerApplicationService / PaymentCustomer register(MerchantCustomerReference reference, IdempotencyKey key) | 商店内一意の不透明参照、PSP顧客ID作成 |
| 02 | 同上 / List<PaymentCustomer> search(MerchantCustomerReference reference) | 応答喪失時のexact検索、最大1件 |
| 03 | 同上 / PaymentCustomer lookup(PaymentCustomerId id) | 商店内顧客照会 |
| 04 | 同上 / PaymentMethod registerMethod(PaymentCustomerId customerId, MockInstrumentCode instrumentCode, IdempotencyKey key) | 既知の模擬fixtureだけをトークン化、実カード入力なし |
| 05 | 同上 / Page<PaymentMethod> searchMethods(PaymentCustomerId customerId, Pageable pageable) | 当該顧客の登録済み手段、表示用ブランド/末尾の模擬値 |
| 06 | 同上 / PaymentMethod lookupMethod(PaymentCustomerId customerId, PaymentMethodId id) | 所属確認、単一手段 |
| 07 | 同上 / void deactivateMethod(PaymentCustomerId customerId, PaymentMethodId id, IdempotencyKey key) | 新規オーソリに使えなくする、既成立与信・返金を壊さない |
| 19 | 同上 / MockVerification issueVerification(PaymentCustomerId customerId, PaymentMethodId methodId, MockConfirmation confirmation, IdempotencyKey key) | デモ専用確認、所属・ACTIVE・固定fixture確認、短期opaque token発行 |
| 20 | 同上 / MockVerification lookupVerification(VerificationId id) | 状態照会は発行済みID/期限/使用済み可否のみ、生token非返却 |
| 08 | AuthorizationApplicationService / Authorization authorize(PaymentCustomerId customerId, PaymentMethodId methodId, MerchantAttemptId attemptId, Money charge, MockVerificationToken token, IdempotencyKey key) | 所属・金額・模擬確認・重複防止、結果/与信期限 |
| 09 | 同上 / List<Authorization> search(MerchantAttemptId attemptId) | 一意なEC試行検索、応答喪失、最大1件 |
| 10 | 同上 / Authorization lookup(AuthorizationId id) | PSP確定結果、期限、確認中の状態 |
| 11 | 同上 / AuthorizationVoid voidAuthorization(AuthorizationId id, IdempotencyKey key) | 与信取消、一与信一取消、captureと排他 |
| 12 | 同上 / AuthorizationVoid lookupVoid(AuthorizationId id) | 応答喪失時の取消状態照会 |
| 13 | 同上 / Capture capture(AuthorizationId id, Money charge, IdempotencyKey key) | 与信済み期限内・固定全額のみ、一回、取消と排他 |
| 14 | 同上 / List<Capture> searchCaptures(AuthorizationId id) | 元与信でexact検索、最大1件 |
| 15 | 同上 / Capture lookupCapture(CaptureId id) | 売上確定結果 |
| 16 | RefundApplicationService / Refund refund(CaptureId id, MerchantRefundReference refundReference, Money amount, IdempotencyKey key) | 全/一部返金、一意取引、累積上限保護 |
| 17 | 同上 / List<Refund> search(MerchantRefundReference reference) | 金融返品操作のexact検索、最大1件 |
| 18 | 同上 / Refund lookup(RefundId id) | 確定返金結果 |

## 2. 模擬支払手段・オーソリの契約

- PSP顧客IDはランダム不透明UUID、ECはmemberIdとPSP顧客ID（別ID）を腹持ち。PSPのmerchantCustomerReferenceはランダムなEC側参照でメール/氏名/住所ではない。複数手段を登録でき、削除（論理無効化）／照会。新規カード登録は模擬InstrumentCodeの許可済みリストから選ぶ（ブランド・末尾も固定fixture）。EC/BFF/PSPが実PANやCVCを受け取らないUI、カード番号形式を模造生成して入力させない。保存カードの再確認はmock verification token（実CVCではない）で表し、期限付き・商店/顧客/手段に束縛された一回限りの不透明値。限られたデモ設定で許可された模擬確認（MockConfirmation = CONFIRM_FIXTURE、実CVC入力なし）をECから受け、UC19で顧客/手段を照合し5分の確認tokenを発行する。tokenは一意verificationIdとmerchant/手段をサーバー専用鍵で認証した不透明値。Idempotency-Key再送時は同一発行IDから同じtokenを返せるようにし、生tokenをロギング・DB永続化しない（ダイジェストと発行ID・鍵版・有効期限・使用済み判定）。鍵版は既発行tokenの有効期限までは保持し、ブラウザにtokenを直接公開せずEC backendで扱う。本物の3DS・カード会社認証・実課金は対象外。
- JPY整数円、与信・capture・返金の正額のみ。全額ポイント値引はEC側でPSPを呼ばない。authorizeはmerchant＋merchantAttemptId一意、支払手段がACTIVEかつ該当顧客所属、検証参照が有効/未消費。同一試行の冪等再送を先に認可・入力fingerprintで判定し、消費済みtokenでも同じ結果を再取得可。異なる試行では確認をやり直す。拒否も試行結果として保持。成功の模擬与信期限は設定の現実的な短期値（初期デモ7日候補、テスト時計で短縮）。期限時刻は成功確定時刻を起点に固定。
- ECはオーソリがAUTHORIZEDとなるまで注文成功扱いしない。PSP通信上のtimeoutや送達不明はECのUNKNOWN、本当に拒否されたかはPSP照会で確認。同じキー・merchantAttemptIdの検索からPSP確定状態/IDを解決。検索0件は「未観測」だけで未実行の保証ではない。別キーの支払を開始しない。

```mermaid
stateDiagram-v2
  [*] --> PENDING
  PENDING --> AUTHORIZED
  PENDING --> DECLINED
  AUTHORIZED --> VOID_PENDING
  AUTHORIZED --> CAPTURE_PENDING
  AUTHORIZED --> EXPIRED
  VOID_PENDING --> VOIDED
  VOID_PENDING --> AUTHORIZED: 明確失敗・期限内
  VOID_PENDING --> EXPIRED: 明確失敗・期限後
  CAPTURE_PENDING --> CAPTURED
  CAPTURE_PENDING --> AUTHORIZED: 明確失敗・期限内
  CAPTURE_PENDING --> EXPIRED: 明確失敗・期限後
  CAPTURED --> [*]
  VOIDED --> [*]
  DECLINED --> [*]
  EXPIRED --> [*]
```

- 取消とcaptureはAuthorizationをロック、現在状態・期限・未確定operationを照合。オーソリ結果PENDING中の新capture/voidは409（ECは結果確認して遅延成功を同じ取消キーでvoidする）。明確な取消成功、期限切れ（capture未実行確定）は精算なし。EXPIREDに対するvoidは未実行/取消不要の確定結果として返す。CLAIM済みCAPTURE_PENDINGは与信期限を超えても勝手に失敗扱いしない。captureは要求受理時にAUTHORIZEDと期限内を確認した一件のみ、元与信と同額（部分capture/金額変更/再オーソリ/分割出荷は対象外）。capture済みはvoid不可、返金の別操作。明確拒否で別キーのcaptureを無条件許可せず、デモ初期は運用へ。返品はcapture成功後のみ。 
- 認証済みmerchant/operation/Idempotency-Keyの組と正規化入力digestを一意。元取引単位にも一意業務キーを設け、別Idempotency-Keyで同じ試行/元与信を再実行しない。異なる入力で同じキー又は業務IDを再利用すると409。論理取消/無効化があっても元capture/refundの履歴を消さない。
- 模擬結果の再現：許可されたfixtureの固定結果と指定mock profile（通常成功/拒否/受理前接続失敗/確定後応答喪失/遅延確定等）を検証環境限定で設定する。商店一般APIに arbitrary outcome 指定を公開しない。受理後の明確な結果と effectiveAt を同一TXで固定・永続化。遅延時はPENDINGと初回予定を返し、GETは時刻と永続状態から実効結果を計算（副作用なし）、次回変更TXで期限/実効状態を再評価・確定履歴を保存。必要に応じmock HTTPアダプタ/テスト専用fault injectionでDB commit後の切断を再現、再送は同一operation・同一結果。未知状態から別の操作を勝手に成功扱いしない。実世界のPSP挙動そのものの保証ではない。レスポンスにはID・状態・金額・確定/期限時刻・許可された失敗コードのみ。ECジョブは既合意の#16、一方PSPに追加の常駐ジョブは不要。

## 3. 返金

元captureがSUCCEEDEDで同一商店に属することを確認。1返金取引はmerchantRefundReference（ECの永続返金操作ID）で一意。返金正額<=元capture額−確定返金累計−結果未確定予約返金額。元Capture行ロックの下で返金枠を予約/確定/解除、同時返金の上限超過を防ぐ。返金要求受理時にPENDINGを記録し、確定済み応答消失も照会できる。明確拒否時のみ枠を解放、遅延成功・結果不明のまま新キー再試行不可。全額返金後も元captureと返金履歴不変。返金後の残在庫/ポイント/原価格/税の管理はEC/他基盤、PSPは金銭額だけ。ECのカード返金0円はPSP呼出なし。再試行が必要なら元取引の明確失敗後に新merchantRefundReferenceをECが永続化する（同一返品での重複はEC管理）。capture/refund結果と枠の記録を同一TX、定期ジョブ不要のmock時刻評価。#18の金融確定と再入庫完了が独立であることを妨げない。

## 4. 物理ERD候補

```mermaid
erDiagram
  PAYMENT_CUSTOMER ||--o{ PAYMENT_METHOD : owns
  PAYMENT_METHOD ||--o{ MOCK_VERIFICATION : verifies
  PAYMENT_METHOD ||--o{ AUTHORIZATION : authorizes
  AUTHORIZATION ||--o| AUTHORIZATION_VOID : voids
  AUTHORIZATION ||--o| CAPTURE : captures
  CAPTURE ||--o{ REFUND : refunds
  PAYMENT_CUSTOMER {
    uuid id PK
    varchar(128) merchant_id
    uuid merchant_reference
  }
  PAYMENT_METHOD {
    uuid id PK
    uuid customer_id FK
    varchar(32) mock_instrument_code
    varchar(32) state
    varchar(128) brand
    varchar(4) last_four
    timestamptz created_at
  }
  MOCK_VERIFICATION {
    uuid id PK
    varchar(64) token_digest UK
    varchar(32) key_version
    uuid method_id FK
    timestamptz expires_at
    timestamptz used_at
  }
  AUTHORIZATION {
    uuid id PK
    uuid method_id FK
    varchar(128) merchant_id
    uuid merchant_attempt_id
    bigint amount
    varchar(3) currency
    varchar(32) state
    varchar(32) final_outcome
    timestamptz effective_at
    timestamptz expires_at
    varchar(128) failure_code
    bigint version
  }
  AUTHORIZATION_VOID {
    uuid authorization_id PK
    varchar(32) state
    varchar(32) final_outcome
    timestamptz effective_at
    varchar(128) failure_code
  }
  CAPTURE {
    uuid id PK
    uuid authorization_id UK
    bigint amount
    varchar(3) currency
    varchar(32) state
    varchar(32) final_outcome
    timestamptz effective_at
    varchar(128) failure_code
  }
  REFUND {
    uuid id PK
    uuid capture_id FK
    varchar(128) merchant_id
    uuid merchant_refund_reference
    bigint amount
    varchar(3) currency
    varchar(32) state
    varchar(32) final_outcome
    timestamptz effective_at
    varchar(128) failure_code
  }
  PSP_OPERATION {
    varchar(128) merchant_id PK
    varchar(64) operation PK
    varchar(64) key_hash PK
    varchar(64) input_hash
    varchar(128) result_ref
    timestamptz created_at
  }
```

- PAYMENT_CUSTOMER UNIQUE(merchant_id,merchant_reference)。親のmerchant範囲確認、外部memberId/PIIなし。PAYMENT_METHOD ACTIVE/INACTIVE、mock fixture限定、brand/last_fourは固定の模擬表示値。外部所有APIのlookup/search/immutable token ID。原番号、実CVC、実トークンなし。
- MOCK_VERIFICATION token_digestは一方向、method所有者/merchantから束縛確認、期限/使用済み nullable。与信初回受理と使用済み更新を同一TX。必要に応じfixtureの発行時刻/テスト環境設定を保持。
- AUTHORIZATION merchant_attempt_id はmerchant内一意（merchant_id非NULLを認証値から固定し複合UNIQUE、PAYMENT_CUSTOMER→METHOD経由の所属と一致をDB制約/ロックで保証）。正額JPY、期限なしは未確定/拒否、成功時のみ固定。capture.authorization_id/void.authorization_id 各一意・排他（Authorization行ロック）。pending結果は時刻+固定outcomeから評価し、変更TXで実効stateを確定。状態・失敗コードは許可値のみ。
- CAPTUREのamount=元authorization額、一件のみ、merchantを親から照合。REFUNDのmerchant_refund_referenceはmerchant内一意（REFUNDにもmerchant_idを固定保持し元capture所属と一致）、正額JPY、PENDING/SUCCEEDEDの累積<=元capture額（元capture行ロック）、FAILEDは合計に含めない。INDEX(capture_id,state/effective_at)、返金の元参照不変。
- #131共通方針：業務文字列上限はVARCHAR(n)とAPI・Domainで整合（brand/failure_code最大128、last_fourは4桁数字、currencyはJPY、状態・fixture・outcomeは許可値CHECK）。検証済merchant ID最大128、key_version最大32、operation最大64、result_ref最大128。token/key/input digestはSHA-256の小文字16進64文字として保持し、生tokenを永続化しない。DomainはJakarta Bean Validation＋初期化後DomainValidatorでローカル制約、状態遷移・元取引上限等は既存Domain不変条件として担保する。
- PSP_OPERATIONのキー/入力digest/結果参照は追記で一意。元リソースは永続化し、同じキーで別金額/手段/元取引は拒否。結果照会の認可を再確認。業務失敗も永続記録、受付前失敗と状態不明を区別。currencyはJPY、金額範囲と加算overflowを検証。確定時刻はeffective_atと監査時刻を区別。ログは相関ID・状態/許可コード中心、生mock token・資格情報なし。

## 5. 手段別API

[API一覧](api/psp/README.md) を参照。Private mock-psp、EC backend M2Mのみ。正規認証audience/merchant、支払手段、authorize、void、capture、refund、read等の権限を分離。EC BFFや顧客ブラウザから直接接続なし。状態変更はIdempotency-Key、JSON、成功201/Location（作成）、GET200、論理無効化204。正常な決済拒否は取引記録として作成し業務状態で返す（HTTP認証・不正入力とは区別）。一時PENDINGも作成されたリソースとIDを返す。構文400、認証401、権限403、対象404（未観測/秘匿）、業務競合409、入力422、依存障害503。同じキーで初回の確定結果/同じLocation、GETで現在状態。

| UC | Method | Resource |
|---|---|---|
| 01/02 | POST/GET | /payment-customers |
| 03 | GET | /payment-customers/{customerId} |
| 04/05 | POST/GET | /payment-customers/{customerId}/payment-methods |
| 06/07 | GET/DELETE | /payment-customers/{customerId}/payment-methods/{methodId} |
| 19 | POST | /payment-method-verifications |
| 20 | GET | /payment-method-verifications/{verificationId} |
| 08/09 | POST/GET | /authorizations |
| 10 | GET | /authorizations/{authorizationId} |
| 11/12 | POST/GET | /authorizations/{authorizationId}/void |
| 13/14 | POST/GET | /captures |
| 15 | GET | /captures/{captureId} |
| 16/17 | POST/GET | /refunds |
| 18 | GET | /refunds/{refundId} |

一与信の取消は単一の子resource（名詞としてのvoid、一件のAuthorizationVoid）。capture/refundは外部の独自取引IDを照会する独立リソース。検索はmerchantReference/attemptId/authorizationId/refundReferenceのexactで最大1件、支払手段一覧のみPage。未実行保証がない404を最終失敗と誤解しない。

## 6. 受入

#74：模擬手段登録/所属・無効化、正常/拒否/応答喪失/遅延成功・同一試行再送・別入力拒否、期限境界、capture/void競合、ゼロ金額拒否、実課金なし。#98：部分返金・全量・累積上限・PENDINGの枠・二重/過剰拒否・遅延成功/通信失敗と結果照会。実PG並行試験・再起動・M2M拒否・merchant隔離・ログsecret非露出。ECの復旧ジョブとの実結合は後続#77/#80/#100、他基盤の実装完了扱いにしない。
