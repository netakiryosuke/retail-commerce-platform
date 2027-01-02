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
| 01 | PaymentCustomerApplicationService / PaymentCustomer register(MerchantCustomerReference merchantCustomerReference, IdempotencyKey idempotencyKey) | 商店内一意の不透明参照、PSP顧客ID作成 |
| 02 | 同上 / List<PaymentCustomer> search(MerchantCustomerReference merchantCustomerReference) | 応答喪失時のexact検索、最大1件 |
| 03 | 同上 / PaymentCustomer lookup(PaymentCustomerId paymentCustomerId) | 商店内顧客照会 |
| 04 | 同上 / PaymentMethod registerMethod(PaymentCustomerId paymentCustomerId, MockInstrumentCode mockInstrumentCode, IdempotencyKey idempotencyKey) | 既知の模擬fixtureだけをトークン化、実カード入力なし |
| 05 | 同上 / Page<PaymentMethod> searchMethods(PaymentCustomerId paymentCustomerId, Pageable pageable) | 当該顧客の登録済み手段、表示用ブランド/末尾の模擬値 |
| 06 | 同上 / PaymentMethod lookupMethod(PaymentCustomerId paymentCustomerId, PaymentMethodId paymentMethodId) | 所属確認、単一手段 |
| 07 | 同上 / void deactivateMethod(PaymentCustomerId paymentCustomerId, PaymentMethodId paymentMethodId, IdempotencyKey idempotencyKey) | 新規オーソリに使えなくする、既成立与信・返金を壊さない |
| 19 | 同上 / MockVerification issueVerification(PaymentCustomerId paymentCustomerId, PaymentMethodId paymentMethodId, MockConfirmation mockConfirmation, IdempotencyKey idempotencyKey) | デモ専用確認、所属・ACTIVE・固定fixture確認、短期opaque token発行 |
| 20 | 同上 / MockVerification lookupVerification(VerificationId mockVerificationId) | 状態照会は発行済みID/期限/使用済み可否のみ、生token非返却 |
| 08 | AuthorizationApplicationService / Authorization authorize(PaymentCustomerId paymentCustomerId, PaymentMethodId paymentMethodId, MerchantAttemptId merchantAttemptId, Money authorizationAmount, MockVerificationToken mockVerificationToken, IdempotencyKey idempotencyKey) | 所属・金額・模擬確認・重複防止、結果/与信期限 |
| 09 | 同上 / List<Authorization> search(MerchantAttemptId merchantAttemptId) | 一意なEC試行検索、応答喪失、最大1件 |
| 10 | 同上 / Authorization lookup(AuthorizationId authorizationId) | PSP確定結果、期限、確認中の状態 |
| 11 | 同上 / AuthorizationVoid voidAuthorization(AuthorizationId authorizationId, IdempotencyKey idempotencyKey) | 与信取消、一与信一取消、captureと排他 |
| 12 | 同上 / AuthorizationVoid lookupVoid(AuthorizationId authorizationId) | 応答喪失時の取消状態照会 |
| 13 | 同上 / Capture capture(AuthorizationId authorizationId, Money captureAmount, IdempotencyKey idempotencyKey) | 与信済み期限内・固定全額のみ、一回、取消と排他 |
| 14 | 同上 / List<Capture> searchCaptures(AuthorizationId authorizationId) | 元与信でexact検索、最大1件 |
| 15 | 同上 / Capture lookupCapture(CaptureId captureId) | 売上確定結果 |
| 16 | RefundApplicationService / Refund refund(CaptureId captureId, MerchantRefundReference merchantRefundReference, Money refundAmount, IdempotencyKey idempotencyKey) | 全/一部返金、一意取引、累積上限保護 |
| 17 | 同上 / List<Refund> search(MerchantRefundReference merchantRefundReference) | 金融返品操作のexact検索、最大1件 |
| 18 | 同上 / Refund lookup(RefundId refundId) | 確定返金結果 |

## 2. 模擬支払手段・オーソリの契約

- PSP顧客IDはランダム不透明UUID、ECはmemberIdとPSP顧客ID（別ID）を腹持ち。PSPのmerchantCustomerReferenceはランダムなEC側参照でメール/氏名/住所ではない。複数手段を登録でき、削除（論理無効化）／照会。新規カード登録は模擬InstrumentCodeの許可済みリストから選ぶ（ブランド・末尾も固定fixture）。EC/BFF/PSPが実PANやCVCを受け取らないUI、カード番号形式を模造生成して入力させない。保存カードの再確認はmock verification token（実CVCではない）で表し、期限付き・商店/顧客/手段に束縛された一回限りの不透明値。限られたデモ設定で許可された模擬確認（MockConfirmation = CONFIRM_FIXTURE、実CVC入力なし）をECから受け、UC19で顧客/手段を照合し5分の確認tokenを発行する。tokenは一意verificationIdとmerchant/手段をサーバー専用鍵で認証した不透明値。Idempotency-Key再送時は同一発行IDから同じtokenを返せるようにし、生tokenをロギング・DB永続化しない（ダイジェストと発行ID・鍵版・有効期限・使用済み判定）。鍵版は既発行tokenの有効期限までは保持し、ブラウザにtokenを直接公開せずEC backendで扱う。本物の3DS・カード会社認証・実課金は対象外。
- JPY整数円、与信・capture・返金の正額のみ。全額ポイント値引はEC側でPSPを呼ばない。authorizeはmerchant＋merchantAttemptId一意、支払手段がACTIVEかつ該当顧客所属、検証参照が有効/未消費。同一試行の冪等再送を先に認可・入力fingerprintで判定し、消費済みtokenでも同じ結果を再取得可。異なる試行では確認をやり直す。拒否も試行結果として保持。成功の模擬与信期限は設定の現実的な短期値（初期デモ7日候補、テスト時計で短縮）。期限時刻は成功確定時刻を起点に固定。初回受理TXで、予定結果が成功の場合は予定効力時刻とその時点の有効期間設定から予定期限 `planned_expires_at` を固定・永続化する。遅延PENDING中は公開 `expiresAt` をNULLのまま維持し、実効成功時に予定期限と同じ確定期限を設定する。再起動・設定変更・応答消失による再送で予定期限を再計算しない。拒否予定には予定期限を持たない。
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
- 模擬結果の再現：許可されたfixtureの固定結果と指定mock profile（通常成功/拒否/受理前接続失敗/確定後応答喪失/遅延確定等）を検証環境限定で設定する。商店一般APIに arbitrary outcome 指定を公開しない。受理後の明確な結果と effectiveAt を同一TXで固定・永続化。遅延時はPENDINGと初回予定を返し、GETは時刻と永続状態から実効結果を計算（副作用なし）、次回変更TXで期限/実効状態を再評価・確定履歴を保存。必要に応じmock HTTPアダプタ/テスト専用fault injectionでDB commit後の切断を再現、再送は同一operation・同一結果。未知状態から別の操作を勝手に成功扱いしない。実世界のPSP挙動そのものの保証ではない。レスポンスには認可済みの取引ID・状態・金額・確定/期限時刻・許可された失敗コードのみ。#250 の追加属性（元支払手段ID・captureの実受付時刻、§5.1）も予定結果の非公開を維持する。ECジョブは既合意の#16、一方PSPに追加の常駐ジョブは不要。

## 3. 返金

元captureがSUCCEEDEDで同一商店に属することを確認。1返金取引はmerchantRefundReference（ECの永続返金操作ID）で一意。返金正額<=元capture額−確定返金累計−結果未確定予約返金額。元Capture行ロックの下で返金枠を予約/確定/解除、同時返金の上限超過を防ぐ。返金要求受理時にPENDINGを記録し、確定済み応答消失も照会できる。明確拒否時のみ枠を解放、遅延成功・結果不明のまま新キー再試行不可。全額返金後も元captureと返金履歴不変。返金後の残在庫/ポイント/原価格/税の管理はEC/他基盤、PSPは金銭額だけ。ECのカード返金0円はPSP呼出なし。再試行が必要なら元取引の明確失敗後に新merchantRefundReferenceをECが永続化する（同一返品での重複はEC管理）。capture/refund結果と枠の記録を同一TX、定期ジョブ不要のmock時刻評価。#18の金融確定と再入庫完了が独立であることを妨げない。

## 4. 物理ERD候補

表名は物理複数形snake_caseに統一する。Domainクラスの単数形（PaymentCustomer、AuthorizationVoid等）、HTTPリソース・JSONフィールドは変更しない。

```mermaid
erDiagram
  payment_customers ||--o{ payment_methods : owns
  payment_methods ||--o{ mock_verifications : verifies
  payment_methods ||--o{ authorizations : authorizes
  authorizations ||--o| authorization_voids : voids
  authorizations ||--o| captures : captures
  captures ||--o{ refunds : refunds
  payment_customers {
    uuid id PK
    varchar(128) merchant_id
    uuid merchant_reference
  }
  payment_methods {
    uuid id PK
    uuid customer_id FK
    varchar(32) mock_instrument_code
    varchar(32) state
    varchar(128) brand
    varchar(4) last_four
    timestamptz created_at
  }
  mock_verifications {
    uuid id PK
    varchar(64) token_digest UK
    varchar(32) key_version
    uuid method_id FK
    timestamptz expires_at
    timestamptz used_at
  }
  authorizations {
    uuid id PK
    uuid method_id FK
    varchar(128) merchant_id
    uuid merchant_attempt_id
    bigint amount
    varchar(3) currency
    varchar(32) state
    varchar(32) final_outcome
    timestamptz effective_at
    timestamptz planned_expires_at
    timestamptz expires_at
    varchar(128) failure_code
    bigint version
  }
  authorization_voids {
    uuid authorization_id PK, FK
    varchar(32) state
    varchar(32) final_outcome
    timestamptz effective_at
    varchar(128) failure_code
  }
  captures {
    uuid id PK
    uuid authorization_id UK, FK
    bigint amount
    varchar(3) currency
    varchar(32) state
    varchar(32) final_outcome
    timestamptz effective_at
    varchar(128) failure_code
  }
  refunds {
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
  psp_operations {
    varchar(128) merchant_id PK
    varchar(64) operation PK
    varchar(64) key_hash PK
    varchar(64) input_hash
    varchar(128) result_ref
    timestamptz created_at
  }
```

- payment_customers UNIQUE(merchant_id,merchant_reference)。親のmerchant範囲確認、外部memberId/PIIなし。payment_methods ACTIVE/INACTIVE、mock fixture限定、brand/last_fourは固定の模擬表示値。外部所有APIのlookup/search/immutable token ID。原番号、実CVC、実トークンなし。
- mock_verifications token_digestは一方向、method所有者/merchantから束縛確認、expires_atは必須、used_atは未使用時NULL（使用済み時刻）。与信初回受理と使用済み更新を同一TX。必要に応じfixtureの発行時刻/テスト環境設定を保持。
- authorizations merchant_attempt_id はmerchant内一意（merchant_id非NULLを認証値から固定し複合UNIQUE、payment_customers→payment_methods経由の所属と一致をDB制約/ロックで保証）。正額JPY、公開期限なしは未確定/拒否、成功時のみ固定。planned_expires_at は成功予定の場合のみ非NULLかつ effective_at より後で不変とし、拒否予定ではNULLとする。実効成功後の expires_at は planned_expires_at と一致させる。captures.authorization_id/authorization_voids.authorization_id 各一意・排他（Authorization行ロック）。pending結果は時刻+固定outcomeから評価し、変更TXで実効stateを確定。状態・失敗コードは許可値のみ。
- capturesのamount=元authorization額、一件のみ、merchantを親から照合。refundsのmerchant_refund_referenceはmerchant内一意（refundsにもmerchant_idを固定保持し元capture所属と一致）、正額JPY、PENDING/SUCCEEDEDの累積<=元capture額（元capture行ロック）、FAILEDは合計に含めない。INDEX(capture_id,state/effective_at)、返金の元参照不変。
- psp_operationsのキー/入力digest/結果参照は追記で一意。元リソースは永続化し、同じキーで別金額/手段/元取引は拒否。結果照会の認可を再確認。業務失敗も永続記録、受付前失敗と状態不明を区別。currencyはJPY、金額範囲と加算overflowを検証。確定時刻はeffective_atと監査時刻を区別。captureの初回受理時刻は、同一merchant・CAPTURE操作・captureIdの結果参照に一意に対応する `psp_operations.created_at` を同じ受理TXで固定する（CAPTUREでは UNIQUE(merchant_id, operation, result_ref)、冪等再送は既存操作を参照する）。復元時も元与信の authorized effective_at ≤ CAPTURE.created_at < authorizations.expires_at、かつ CAPTURE.created_at ≤ captures.effective_at を照合する。遅延確定のeffective_atは期限を跨いでもよいが、受理時刻のない記録・期限外の受理・受理前の確定を成功扱いしない。与信の確認token消費時刻は同一受理TXで AUTHORIZE.created_at と一致させ、AUTHORIZE.created_at ≤ authorizations.effective_at を保証し、再送で再消費・更新しない。ログは相関ID・状態/許可コード中心、生mock token・資格情報なし。

### 4.1 API・Domain・DB制約の整合（#131/#144）

既存OpenAPIの型・意味・範囲を正本とする。JavaのApplicationService引数名は明確化するが、Controllerは既存の `merchantReference`、`customerId`、`methodId`、`amount` 等のHTTP名をそのまま使う。

| 対象 | Domain/API | DB |
|---|---|---|
| 各PSP取引ID、merchant顧客参照/試行/返金参照 | UUIDを持つ型付きID・参照値（@NotNull）。EC発行の値は不透明参照であり、PIIを含まない | UUID、PK/FK/一意性は図・上記に従う。外部EC IDをサービス間FKにしない |
| merchant_id | 検証済SecurityContextから導出した商店識別子、非空・最大128。リクエストで任意指定させない | VARCHAR(128)、非空CHECK。親リソースとのmerchant一致は既存の制約・ロックで確認 |
| mock_instrument_code / state / final_outcome | fixtureはMOCK_VISA/MOCK_MASTERCARD/MOCK_DECLINEのみ。支払手段状態はACTIVE/INACTIVE、与信stateはPENDING/AUTHORIZED/DECLINED/EXPIRED/VOID_PENDING/VOIDED/CAPTURE_PENDING/CAPTURED、取消/capture/refund stateはPENDING/SUCCEEDED/FAILED。final_outcomeは実効状態とは別の固定確定結果（実装する各操作で許可された結果のみ） | VARCHAR(32)＋各列の許可値CHECK。final_outcomeの保存表現は実装時に既存状態遷移・遅延確定要件を満たす許可値に固定 |
| brand、lastFour | brandは1〜128 Unicodeコードポイント。lastFourはASCII数字4桁、先頭ゼロを保持するString。どちらも既知fixtureの固定表示値のみ | VARCHAR(128)・非空CHECK、VARCHAR(4)・4桁数字CHECK。実カード情報なし |
| failureCode | nullable、値があるとき1〜128コードポイント・許可された失敗コードのみ | VARCHAR(128)、非NULL時の長さ/許可値CHECK |
| amount / currency | MoneyはJPY正整数円、1〜9,007,199,254,740,991（JSON安全整数上限、@Min/@Max等）、整数型long。浮動小数・丸め・負額による返金表現なし | BIGINT・範囲CHECK、VARCHAR(3)・JPY固定CHECK。captureは与信全額、返金の累積上限と加算overflowは既存ロック/Domainで防止 |
| confirmation | 模擬確認要求（UC19）の `confirmation` は `CONFIRM_FIXTURE` 固定値のみ。実CVC・実カード情報を受け付けない | confirmationの生値・列を保持しない |
| verificationToken | UC19で発行する商店・顧客・手段に束縛された短期一回限りの不透明な模擬token。既存OpenAPIで1〜128 Unicodeコードポイント、発行時も上限を検証。与信入力では発行済みtokenの認証・所属・有効期限・未使用を検証し、`CONFIRM_FIXTURE` 固定値の制約を適用しない。状態照会では返さない | 生token列なし。token_digestはSHA-256の小文字16進64文字（VARCHAR(64)、固定長/形式CHECK、一意）、key_versionは非空・最大32（VARCHAR(32)）。鍵自体はDBに置かない |
| Idempotency-Key、key_hash / input_hash | HTTP必須、16〜128文字（既存OpenAPI）。元キーを切捨て・別キーへ正規化せず、既合意の入力digestを使う | 生キーを保持せず、両hashは小文字16進64文字（VARCHAR(64)＋形式CHECK） |
| operation / result_ref | 非空の内部操作名・確定結果参照、最大64/128。操作名は実装時に許可値集合を固定、結果参照は取引識別子を安全に表す。生token・資格情報・PIIなし | VARCHAR(64)/VARCHAR(128)＋非空CHECK、操作名は許可値CHECK。結果参照方式は変更しない |
| 時刻・version | API date-time ↔ Instant（サーバーClock）、使用済みフラグや結果時刻は既存保存状態から導出、内部版はlong・0以上 | TIMESTAMPTZ、versionはBIGINT＋非負CHECK。サーバー生成・保存時刻はPGのマイクロ秒精度で確定し、復元で期限境界や実効結果が変わらないことを検証 |

各列は原則NOT NULL。例外は `mock_verifications.used_at`（未使用時）、`authorizations.expires_at`（未確定/拒否時）、`authorizations.planned_expires_at`（拒否予定時）、各取引の `failure_code`（失敗なしの場合）。効力予定時刻・確定結果は既存のPENDING遅延再現に必要なため、受理時に保存し、APIのcompletedAt/authorizedAtがPENDINGではNULLであることと区別する。生token・実カード証憑・任意の外部JSONは保持しないためTEXT/JSON/JSONB列は追加しない。

OpenAPIとPostgreSQL UTF-8の文字数はUnicodeコードポイント単位。Java String.length()/標準@Size(CharSequence)はUTF-16コードユニット単位なので補助文字で不一致となる。自由な文字列の長さはNotNullとコードポイント数のBean Validation制約（独自Constraintまたは同等の明示検証）を共通化する。結合文字は別コードポイント、書記素クラスタやバイト数では数えない。OpenAPIが禁止していない空白だけの値をtrim/@NotBlankだけで新たに拒否しない。固定ASCII値・enum・digestは厳密な形式/許可値を検証。DB非対応NULや不正サロゲートは切捨てや代替変換せず安全な入力違反にする。Idempotency-KeyはHTTP実装で表現できる値を受け、長さ・ハッシュの意味が変わらないことを再送試験で確かめる。発行tokenは既存の不透明値・秘密を守り、長さ検証に失敗しても値をログへ出さない。

Jakarta Bean Validation（@NotNull、@Min/@Max、@Pattern、@Valid等）と、Spring非依存の共通DomainValidator（ValidatorFactory/Validator再利用）でローカル制約を保証する。直接構築/Factory/復元のすべてで初期化後に明示実行。recordのcompact constructorで暗黙代入前のthisを検証せず、必要に応じ明示canonical constructorで代入後に実施する。更新後も不変条件を維持する。無効値はConstraintViolationException等で拒否し、失敗値/merchant/秘密/生tokenをエラー・ログに露出しない。Controller検証のみで済ませない。復元でnullを0や空文字に補正しない。

既存の商店/顧客/手段の所属、確認tokenの消費・期限、与信/capture/void排他、金額同一・返金枠、冪等/照会、PENDINGの予定結果はDomainと既存TX/ロックで維持する。Bean Validationの項目制約で置換しない。期限を過ぎた保存レコード自体は復元可能とし、既存の実効状態評価で判定する。

### 4.2 変更操作の冪等ダイジェスト・模擬結果の実装契約（#74 PO承認）

[#74 PO合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/74#issuecomment-8281741633) により、[会員 #299](MEMBER_API_ERD_USECASES.md) と同じ用途分離HMAC方針を模擬PSP変更操作にも採用する。対象はUC11/08/13、後続UC16。既存UC署名、HTTP、ERD/DDL、金額/状態、認可を変更しない。UC16の永続化・操作名追加は後続実装で扱う。

**専用鍵・安全性。** PSP操作専用の暗号学的乱数32byte鍵でHMAC-SHA-256を計算する。会員基盤、PSP確認token、認証など他用途の鍵と共有しない。信頼された環境秘密管理から全インスタンスへ同じ鍵を供給する。ASは認証済みmerchantと検証済み実業務引数に結び付け、鍵・暗号はInfrastructureへ閉じる。生の操作キー、確認token、鍵、HMAC前の入力bytesはDB・ログ・例外へ出さず、外部から渡る計算済みhashを信用しない。保存値はHMACの結果32byteを小文字16進64字にした既存key_hash/input_hashである。確認token自身の既存token_digest契約は変更しない。

**format v1（バイト順・フィールド順を固定）。** 以下の連結記号 `||` はbyte列の連結であり区切り文字は挿入しない。文字列 `S(s)` は正しいUnicode scalar列のUTF-8（BOMなし）を、4byte unsigned big-endianのUTF-8 byte数 + UTF-8 bytesで表す。既存長さ・NUL・不正サロゲート制約を先に検証し、置換、trim、NFC、大小文字変換をしない。UUID `U(id)` は標準UUIDの16byte（上位64bit→下位64bit、それぞれbig-endian、wireの文字列表記は別途既存正本制約）。金額 `Y(amount)` は既存正額・安全整数上限内の8byte big-endian整数（正値、浮動小数なし）、通貨 `C` は検証済み固定ASCII3byte `JPY`。操作名/用途ラベルは大小文字を含め下記固定ASCIIをSで符号化する。

```text
prefix(label, operation, merchant) =
  S("psp-operation/v1") || S(label) || S(merchant) || S(operation)
key_hash   = lowerHex(HMAC-SHA-256(secret, prefix("KEY", operation, merchant) || S(originalIdempotencyKey)))
input_hash = lowerHex(HMAC-SHA-256(secret, prefix("INPUT", operation, merchant) || inputFields))
```

| 操作名（固定） | inputFields（順序固定、すべて実業務引数） |
|---|---|
| VOID | U(authorizationId) |
| AUTHORIZE | U(paymentCustomerId) \|\| U(paymentMethodId) \|\| U(merchantAttemptId) \|\| Y(authorizationAmount.amount) \|\| C \|\| S(originalMockVerificationToken) |
| CAPTURE | U(authorizationId) \|\| Y(captureAmount.amount) \|\| C |
| REFUND（後続） | U(captureId) \|\| U(merchantRefundReference) \|\| Y(refundAmount.amount) \|\| C |

同一入力とは上記で得た同一bytes。JSONの空白・プロパティ順・エスケープ形式には依存しない。Idempotency-Keyはkey_hash側で照合し、サーバー採番値、受理時刻、mock profile、予定結果はinput_hashに含めない。formatや鍵を変更する場合は保存済み操作記録の互換・移行を別途承認し、無断で並存/上書きしない。

**固定synthetic vector（実秘密を使わない）**：key bytes hex `000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f`、merchant=`fixture-merchant`、元キー=`fixture-key-123456`。UUID `u(n)` は `018f0000-0000-7000-8000-` + nの12桁小文字hex（1〜6を使用）；VOID u(1)、AUTHORIZE u(2),u(3),u(4),1000,JPY,`fixture-verification`、CAPTURE u(1),1000,JPY、REFUND u(5),u(6),300,JPY。テストは各操作の組立bytesとHMACを固定し、少なくとも以下を独立照合する。

| 操作 | key_hash | input_hash |
|---|---|---|
| VOID | 883a93600f8fe6b014491e157ac196962c75fbbbeee531ce2a1ca8251673269d | 4b2bd359b4dab8d1e35309afbe7d347b18074c972fd2fb4e54e55e8104db5c3a |
| AUTHORIZE | ad4f3fdf27f8d78a96fd50572a875d05374e5d679d2565b2be649e03882816b7 | 8e61ad7ea00060b92601291c4c482a2752d9ec27fd79887875a4b619ca075ab0 |
| CAPTURE | 589029d8cd675ace9c80a42498c5fa17235cb1da5faa56b4ad3bd488120eab49 | 6691aa3a65eb6bfb45898d110ffabac52e28587f72ea2d8b500aa4b557f89140 |
| REFUND（後続） | ccf6b25bd2f948c6c0d20a45721481e04bd660534086a60ebeb899443c209f1d | c90510e1bd278ab55e936a666749ff3e7ec37e5ed132db93b0f82d108e094a6d |

VOIDのHMAC入力そのもの（hex）は次の固定値。残りの操作も上記の関数と固定引数から全byte列を検証する。

```text
KEY   000000107073702d6f7065726174696f6e2f7631000000034b455900000010666978747572652d6d65726368616e7400000004564f494400000012666978747572652d6b65792d313233343536
INPUT 000000107073702d6f7065726174696f6e2f763100000005494e50555400000010666978747572652d6d65726368616e7400000004564f4944018f0000000070008000000000000001
```

**鍵連続性・環境境界。** 設定は操作鍵の秘密値と、その不変の秘密管理上の版/対象環境への割当を分離する。DBと鍵の対応記録を初回導入時から維持し、変更機能を有効化する前にデプロイ管理で独立照合（変更可能なaliasを証拠にしない）。同一DBを使う全インスタンスの同一鍵版・同一割当を保証する。鍵欠損、不正長、版/割当不一致、鍵喪失、継続性確認不能のときは変更操作をfail closedとする。正長の別鍵は長さ検査だけでは検出できず、任意の新鍵で起動して古いキーを見落としてはならない。既存read-only認可は変えない。現psp_operationsに鍵版・期限列はない。会員側7日保持の転用、鍵の上書き・オンラインローテーション/複数世代移行・保持期限・DDL/永続連続性証拠の新設は別PO判断。

**操作別のTXと再送。** Method Securityで確定済みPSP認証型とUC別scopeをTX前に検証し、商店を認証主体から解決する。対象を認可して同一キー・同入力の成功/失敗/PENDINGの既存記録を再取得し、別ID・受理時刻・予定結果・確認消費を作り直さない。同一キーの別入力は409。別対象への同キー並行実行のPK競合は子取引も含むTX全体rollbackと既存の409境界を維持する。未受理の結果を成功扱いしない。

- UC11/13：元Authorization行ロック下でキー、対象、現在状態/期限、未確定操作を照合。一与信一取消・一capture、相互排他を保ち、同じ元取引・同じ操作の別キーは409。子取引と操作記録を同一TXで保存する。期限切れの取消不要成功も既存Domainの結果。
- UC08：merchant＋merchantAttemptId一意、同試行別キー再実行不可。顧客・手段・確認の所属、ACTIVE、期限・未消費を承認済みTX/ロック下で再照合し、確認消費・Authorization・操作記録を同一TXで保存。未生成Authorizationの行ロックを前提にしない。同じキーの再送は消費済み確認でも既存結果を取得し再消費しない。
- UC16（後続）：merchant＋merchantRefundReferenceを一返金操作とし、その同じrefの別キー再実行・別入力は拒否。元Capture行ロックで確定返金＋未確定予約額の累積枠を照合し固定結果/枠/記録を同一TX。正当な別refの複数部分返金と、明確失敗後にECが新refを永続化して再試行する既存契約を維持する。元Captureが同じだけで拒否せず、結果不明中に別キー/refを起こさない。

**通常の決定・隔離試験の固定profile。** 通常実行は承認済みfixtureの決定的な結果（与信は既知の成功fixture成功・MOCK_DECLINE拒否、受理条件を満たす取消/capture/返金は成功）を使う。既存状態/金額/期限/認可の拒否を成功にしない。初回受理の既存Clock時刻をPGマイクロ秒精度で固定する。通常実行の構成に任意のoutcome/遅延/故障を操作する仕組みを持たせない。

| 検証専用の動作 | 固定する条件 |
|---|---|
| 通常/明確拒否 | 許可済みoutcome/failureCode、受理時刻、effectiveAtを初回受理TXで固定。MOCK_DECLINE与信を成功にしない |
| 遅延確定 | 合成専有テストの固定Clockと明示的な正の遅延で初回effectiveAtを固定、PENDING→確定は保存済み値だけで評価。期限跨ぎcaptureも元の受理時刻/決定を変更しない |
| 受理前接続失敗 | テストの通信境界で受理前に失敗を再現し、成功取引/操作記録を作らない |
| 確定後応答喪失 | テストの通信境界でcommit後だけ応答を失い、同じキーで既存結果を再取得可能。commit前成功返却なし |

検証profileは合成・専有のテストだけのアダプタ/beanに限定。通常実行のHTTP body/header/claims/merchant値から選ばない。通常/共有環境での試験profile指定、未知profile、不正期間、許可されない結果組合せは起動/変更時fail closedとし、通常成功への暗黙フォールバック不可。同じキーの再送で選択器を再実行せず、障害/再起動/設定変更後も固定決定と受理時刻を不変に保つ。GETは副作用なし、現在時刻から保存済み決定の実効状態を評価し、次回変更TXで確定値を保存する。PENDINGでは確定時刻・failureCodeはnull、認可済み確定失敗の許可failureCodeは既存応答どおり返す。予定結果/予定時刻/将来失敗コード・試験profileは非公開。env秘密/ログ・HMAC固定vector・並行競合/rollback・未観測再送・異なる商店・境界時刻・構成誤りと再起動の実PGテストを実装時に実行する。

与信の具体的な有効期間（初期7日候補）、UC19発行鍵/確認token具体方式、新規採番/依存、PSP鍵回転・移行/DDLは本承認の対象外。まず新規ID不要のUC11を実装・検証し、他操作は既存承認と依存に従う。

### 4.3 PSP操作鍵の継続性証跡（#74承認済み方針のERD差分案・POレビュー対象）

[#74の提案](https://github.com/netakiryosuke/retail-commerce-platform/issues/74#issuecomment-8293422456) と [PO合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/74#issuecomment-8308342686) を具体化する。現行 `psp_operations` のkey_hash/input_hash等はそのまま。操作記録が0件でも別鍵を検出できるよう各模擬PSP DBに独立した証跡1行だけを追加する。

```mermaid
erDiagram
  psp_operation_key_assignments {
    uuid assignment_id PK
    varchar(32) key_version
    varchar(64) continuity_hmac
  }
```

| 追加列 | 制約・意味 |
|---|---|
| assignment_id | DB ownerが初回に割り当てる不透明な一意ID（UUIDを推奨、新規PK既定に沿いUUIDv7）。merchant_idやDB名とは別。 |
| key_version | NOT NULL、非空・最大32文字を提案。操作専用鍵の固定版識別子。format v1・確認tokenの鍵版とは別。秘密管理の識別子そのものを長さ制限で切捨てない。 |
| continuity_hmac | NOT NULL、小文字16進64桁CHECK。操作専用32byte鍵のHMAC-SHA-256。#476候補の `psp-operation-key-continuity/v1`、割当IDのcanonical UUID文字列・鍵版の長さ付きUTF-8符号化を使用。既存KEY/INPUT digestとは別用途。 |

物理配置はPSP DBのowner管理schema `key_continuity.psp_operation_key_assignments` を推奨。現runtimeが業務schemaを作成できるため、証跡のschema/table ownerを分離し、固定のschema修飾名でSELECTだけを許可する。INSERT/UPDATE/DELETE/TRUNCATE/DDL・所有者へのSET ROLE不可。現runtimeのDBレベルCREATE権限も有効化前に分離し、証跡schema欠損時のruntimeによる再作成を拒否する（既存業務schemaの必要権限は維持）。FK・履歴・監査列・別の管理行は不要。1DB/1鍵割当/1行、起動照合では0件・複数件とも拒否する（割当PKだけでは複数行を禁止できない）。通常のアプリmigration/起動は証跡を作成・上書きしない。

デプロイ側の独立した期待割当ID・版とDBの1行を比較し、#476候補の照合関数に実際のKEY/INPUT計算鍵を使用する。変更操作は既決のdefault無効、明示有効時に欠損/別鍵/別割当/異版/確認不能なら起動拒否。既存読取は維持。既存操作があるDBへ証跡を導入する場合、元鍵・版・DBの独立確認なしに新鍵で証跡を作成しない。完全clone/restoreでは証跡もコピーされるため単独で復元先や復元時点を判定できない。ownerの対応確認と独立した期待割当の照合まで変更を保留する。新たな外部世代台帳や自動復活機構は設けない。

**今回のPO確認は上図の3列・単一行・owner管理の物理差分のみ。** `psp_operations` の鍵版・期限追加、回転/削除/複数世代移行、UC19確認token、会員鍵との共有は対象外。実装DDL/ACL・起動設定/検証・初回/復元手順は後続。Demoの秘密供給はPO判断どおりインフラ設計時に再考する。実環境・実秘密の操作は行わない。

## 5. 手段別API

[API一覧](api/psp/README.md) を参照。Private mock-psp、EC backend M2Mのみ。#284 の [M2M 共通認証契約](ARCHITECTURE.md#m2m-共通認証契約284) と [PSP 商店境界](PSP_M2M_SECURITY_PROPOSAL.md) に従い、`m2m` Realm の `ec-psp`、単一 audience `psp-api`、署名済み azp/sub の登録組、完全一致操作 scope を検証する。認証済み主体からサーバー側設定で単一merchantを固定し、リクエストから選択させない。最大5分の短命 access token と緊急 allowlist 失効を用い、毎要求の introspection は行わない。支払手段、authorize、void、capture、refund、read等の権限を分離。EC BFFや顧客ブラウザから直接接続なし。状態変更はIdempotency-Key、JSON、成功201/Location（作成）、GET200、論理無効化204。正常な決済拒否は取引記録として作成し業務状態で返す（HTTP認証・不正入力とは区別）。一時PENDINGも作成されたリソースとIDを返す。構文400、認証401、権限403、対象404（未観測/秘匿）、業務競合409、入力422、依存障害503。同じキーで初回の確定結果/同じLocation、GETで現在状態。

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

### 5.1 認可済みレスポンスのDomain対応（#250 PO確認済み）

対象はUC04〜06、UC08〜10、UC13〜15の既存レスポンスだけ。以下の2業務属性の追加と意図的な非公開項目の明示を提案する。承認前にPresentationを実装・変更しない。ApplicationService/Repositoryは引き続き既存Domainを返し、HTTPの変換はPresentationに限定する。業務ルール・UC署名・物理ERD・request・HTTPパス/ステータス・既存scope・商店/対象認可は変更しない。

| 既存リソース・scope | Domain/ERDとの対応 | 提案 |
|---|---|---|
| PaymentMethod（作成：`psp.method.write`、検索・照会：`psp.method.read`） | `PaymentMethod.mockInstrumentCode` / `payment_methods.mock_instrument_code` は固定模擬fixture選択子。既存 `brand` / `lastFour` は同じfixtureの固定表示値 | 応答の `mockInstrumentCode` / `instrumentCode` は追加せず、既存のID・`customerId`・状態・模擬ブランド/末尾4桁・作成時刻を維持する。登録requestの `instrumentCode` は変更しない。 |
| Authorization（作成：`psp.authorize`、検索・照会：`psp.authorization.read`） | `Authorization.paymentMethodId` / `authorizations.method_id` は受理時に固定した支払手段ID | 全状態で必須の `paymentMethodId`（canonical UUID、非NULL）を返し、応答喪失時の元試行・支払手段の照合を可能にする。与信requestの既存 `methodId` は変更しない。 |
| Capture（作成：`psp.capture`、検索・照会：`psp.capture.read`） | `Capture.acceptedAt` は受理TXで固定した `psp_operations.created_at`（同じmerchant・CAPTURE・結果参照）に由来し、`captures.effective_at` ではない | 全状態で必須の `acceptedAt`（date-time、非NULL）を返す。受理時刻は再送・実効化で書き換えない。確定済みの場合は元の `completedAt` と区別し、`acceptedAt <= completedAt`。PENDING時は時刻として実受付だけを返し、`completedAt`・`failureCode` はNULL。 |

固定fixture選択子をレスポンスから除外するのは、テスト環境の内部制御入力を通常の決済結果・支払手段表示契約に増やさないため。実装上、既存の模擬ブランド/末尾4桁とfixtureが一対一対応するため、fixture種別が推測不能になることを保証する秘匿ではない。推測不能な表示への変更はこの設計変更に含めない。既知の模擬fixtureが拒否用であっても、個別取引の内部予定結果・確定予定時刻・予定期限・将来失敗コード・fault profileは公開しない。

元支払手段IDは当該与信の業務参照であり、返却しても支払手段自体の読取権限や他商店のリソース参照権限は得られない。Authorizationの内部 `merchantId`（サーバー側認可主体）・内部楽観版（既存の操作はID/冪等キーで排他し外部If-Match契約なし）、`AuthorizationDecision`（予定outcome/effectiveAt/plannedExpiresAt等）、子 `authorizationVoid` / `capture` をそのまま返さない。現在の公開状態と確定済み時刻/許可された失敗コードだけを使う。与信PENDING中の `authorizedAt`・`expiresAt`・`failureCode` はNULLであり、予定結果や予定期限を埋めない。取消結果・capture結果・支払手段詳細の別resourceは既存scope（`psp.authorization.read`、`psp.capture.read`、`psp.method.read`）・対象認可に従い、与信応答に子取引を埋め込んで権限を迂回しない。captureの内部 `OperationDecision` も非公開。元IDを返すことと別resource全体の公開を区別する。

共通でPAN/CVC・実カード情報を受け付けず保存/返却しない。生確認token（UC19の既存発行応答以外）・token digest・冪等key/ハッシュ・認証資格情報・内部操作記録/監査主体・他商店の情報を返さない。JSONの応答型をDomainそのままにできない理由はこの秘密情報・操作別認可の境界であり、画面の都合ではない。認可済み属性のみを明示したPresentation表現を用いる。既存の画面用投影をApplicationService/Repositoryに新設しない。

検証候補：作成・単一照会・exact検索で同一ID/受理時刻を返し、PENDING→確定・冪等再送・期限跨ぎの遅延確定で値が不変。PENDINGで予定結果/時刻/失敗コードを露出しない。別scope、別商店、未認証、非公開フィールドのJSON出力を負例で確認する。Markdown/OpenAPIの全該当応答を同期する。

## 6. 受入

#144設計差分はPOレビュー後に採用。未実装の模擬PSP Domain/DBは #74/#98 の実装でこの制約を引き継ぐ。既適用migrationがあれば書換えず、既存データの妥当性確認・切捨てなしの追加migration、SQL/Mapper/testを更新する。Domain直接構築・復元・状態遷移、null/UUID/enum/hash形式、Unicode境界（0/1/128/129コードポイント・補助文字・結合文字）、ヘッダー15/16/128/129文字、表示末尾4桁・先頭ゼロ、金額0/1/M/M+1・加算overflow、実PGの長さ/CHECK/PK/FK/一意制約、期限境界/再送/並行capture・void/返金枠を確認する。Provider依存・Harness適合・独立/公式レビュー・CIを検証する。設計段階で実行済みにはしない。実カード番号・CVC・実課金・外部カード会社通信はテストにも含めない。

#74：模擬手段登録/所属・無効化、正常/拒否/応答喪失/遅延成功・同一試行再送・別入力拒否、期限境界、capture/void競合、ゼロ金額拒否、実課金なし。#98：部分返金・全量・累積上限・PENDINGの枠・二重/過剰拒否・遅延成功/通信失敗と結果照会。実PG並行試験・再起動・M2M拒否・merchant隔離・ログsecret非露出。ECの復旧ジョブとの実結合は後続#77/#80/#100、他基盤の実装完了扱いにしない。
