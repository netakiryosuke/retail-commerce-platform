# 会員基盤 詳細設計レビュー：ユースケース・ApplicationService・API・ERD

[Issue #115](https://github.com/netakiryosuke/retail-commerce-platform/issues/115) ／ [会員業務規則 #14](MEMBER_LIFECYCLE.md) ／ [API定義書（APIごとのMarkdown）](api/member/README.md) ／ [OpenAPI 3.1](api/member.openapi.json)

## 1. 対象と既存実装との差分

会員基盤（member-service）と顧客/会員管理BFFの会員認証連携について、実装着手前の契約・責務・DB構造をレビューする。#29・#41で承認済み実装は巻き戻さない。現状はV2 migrationと登録/昇格ユースケースの基礎が実装済み。#30のBFFセッションストアは実装済み、Auth.js構成は分割開発中。以下の「追加設計」は後続Issueで実装・検証する（未実装の機能を実装済みと扱わない）。

| 確認した既存成果 | 後続 |
|---|---|
| [Member集約](../services/member/src/main/java/com/netakiryosuke/member/domain/entity/Member.java)：Provisional/Full、昇格時のID/code保持、版、出生日期変更不可 | WITHDRAWN、同意変更、退会中制御 |
| [RegistrationService](../services/member/src/main/java/com/netakiryosuke/member/application/service/RegistrationService.java)：registerProvisional/registerFull/promote、MemberとIdentityLink保存を同じTXで処理 | IdP現在状態確認、冪等キー、公開API認可、業務例外 |
| [V2 migration](../services/member/src/main/resources/db/migration/V2__register_members.sql)：members/registration_consent/identity_link | 退会・同意履歴・冪等/回復・監査 |
| [BFFセッションmigration](../apps/storefront/db/migrations/001_auth_sessions.sql) と002〜004：暗号化トークン、reference_hash、失効ゲート、処理権 | Auth.js v5接続、公開ルート・実Keycloak、専用staff BFFセッションDB |

会員は内部memberIdと表示用UUID codeを区別し、Keycloakのissuer/subjectは独立IdentityLink集約。DomainはSpring/JWT/Keycloak DTOに依存しない。既存Profileの名前・カナ・住所は文字列、birthDateは日付、genderは任意。今回の契約はこの承認済みデータ型を維持し、氏名分割・郵便番号正規化などは勝手に拡大しない。ユーザー入力の長さ・形式はAPI契約で明示し、Domainの不変条件と矛盾させない。入力を受けるApplicationServiceの引数に検証済み主体型を使用（リクエスト本文由来の主体は不可）。RepositoryはDomain集約を返し、専用Read Modelのための分離は導入しない。

## 2. ユースケース図

アクターとユースケースを丸括弧ノードで表示。顧客/スタッフは各BFF、機械主体は閉域のM2M（特定client/scope/audience）経由。匿名/未確認顧客は認証入口以外の会員API不可。IdPのログイン/メール認証UIはKeycloakの責務。

```mermaid
flowchart LR
  U["顧客（確認済み未登録・仮・本）"]
  S["会員管理従業員"]
  EC["ECバック"]
  PT["ポイント基盤"]
  NM["通知送信担当"]
  JOB["後処理担当"]
  subgraph MB["会員基盤"]
    U01(["UC01 仮登録"])
    U02(["UC02 直接本登録"])
    U03(["UC03 本会員昇格"])
    U04(["UC04 本人情報照会"])
    U05(["UC05 プロフィール変更"])
    U06(["UC06 同意変更"])
    U07(["UC07 メール変更・確認済宛先再取得"])
    U08(["UC08 本人退会申請・状況照会"])
    U09(["UC09 会員検索"])
    U10(["UC10 状態／詳細照会"])
    U11(["UC11 代理退会・状況照会"])
    U12(["UC12 主体解決・資格照会"])
    U13(["UC13 登録住所参照"])
    U14(["UC14 確認済み通知宛先取得"])
    U15(["UC15 退会後処理・失敗回復"])
  end
  U --> U01 & U02 & U03 & U04 & U05 & U06 & U07 & U08
  S --> U09 & U10 & U11
  EC --> U12 & U13
  PT --> U12
  NM --> U14
  JOB --> U15
  U08 -. "共通退会" .-> U15
  U11 -. "共通退会" .-> U15
```

```mermaid
flowchart LR
  C["顧客"] --> L(["UC16 登録・メール確認・ログイン"])
  T["従業員"] --> ML(["UC17 MFAログイン"])
  C --> O(["UC18 ログアウト"])
  T --> O
  CB["Keycloak IdP"] --> BC(["UC19 Back-channel logout"])
  subgraph auth["各BFF / 認証基盤"]
    L --> V(["UC20 セッション確立・更新・失効検証"])
    ML --> V
    O --> V
    BC --> V
  end
```

## 3. ユースケース → ApplicationService（設計案）

メソッドはJavaの意味ある型によるシグネチャ案。クラスの責務で束ね、各HTTPメソッドを必ず別クラスにしない。Caller/actor型はApplication境界で信頼済みセキュリティコンテキストから取得（HTTP payloadの値で構築しない）。認可はApplicationServiceでも確認。入力Commandは業務上まとまりのあるものだけ、API Request/Responseとの変換はController。DBの表示用DTOをRepositoryで返さない。Spring AOPのTXは外部公開サービス境界で評価されることを実DBで検証する。

| UC | クラス | メソッド署名案 | 責務・境界 |
|---|---|---|---|
| 01 | RegistrationService（既存拡張） | Member.Provisional registerProvisional(AuthenticatedIdentity identity, RegistrationConsentInput consent, IdempotencyKey key) | IdPの現在有効・メール確認、規約版照合後、Member/IdentityLink/同意/冪等結果を同一TX |
| 02 | 同上 | Member.Full registerFull(AuthenticatedIdentity identity, RegistrationConsentInput consent, Profile profile, IdempotencyKey key) | 直接本登録、必須profile |
| 03 | 同上 | Member.Full promote(AuthenticatedIdentity identity, long expectedVersion, Profile profile, IdempotencyKey key) | 仮会員のみ、元ID/code保持、版・受付競合 |
| 04 | MemberProfileService | OwnMemberProfile getOwnProfile(AuthenticatedIdentity identity) | 本人解決、Memberと現在の確認済メール取得。Profileが存在しない仮会員も扱う |
| 05 | 同上 | Member updateOwn(AuthenticatedIdentity identity, long expectedVersion, MemberPatch input) | 本会員の編集可能項目、DOB不変、同意と同じ版競合 |
| 06 | 同上 | Member updateOwn(AuthenticatedIdentity identity, long expectedVersion, MemberPatch input) | 仮/本、本人のみ、規約履歴は改変せず両販促同意の変更履歴を保存 |
| 07 | MemberProfileService（確認後照会） | VerifiedEmail getVerifiedEmail(AuthenticatedIdentity identity) | Keycloakの変更フローに誘導するのはBFF。PATCHのemailは禁止、確認完了まで旧メール |
| 08 | WithdrawalService | WithdrawalDraft issueRequest(AuthenticatedIdentity identity) / WithdrawalResult withdrawSelf(AuthenticatedIdentity identity, WithdrawalId requestId, long expectedVersion, IdempotencyKey key) / WithdrawalStatus getOwnWithdrawal(AuthenticatedIdentity identity, WithdrawalId requestId) | 同一本人、パスワード直近再認証、依頼ID、準備/確定/中止の永続状態 |
| 09 | MemberAdministrationService | List<MemberSearchResult> search(StaffIdentity staff, MemberCode code) | search権限、完全一致、最小マスク結果、監査 |
| 10 | 同上 | MemberStatusView getStatus(StaffIdentity staff, UUID memberId) / MemberDetailView getDetail(StaffIdentity staff, UUID memberId) | status/detail別権限、照会監査、退会PII不可 |
| 11 | WithdrawalService | WithdrawalResult withdrawDelegated(StaffIdentity staff, UUID memberId, long expectedVersion, DelegationCase caseRef, IdempotencyKey key) / WithdrawalStatus getDelegatedWithdrawal(StaffIdentity staff, UUID memberId, WithdrawalId requestId, DelegationCase caseRef) | MFA・本人確認済案件ID・理由・対象照合、本人と同業務条件、元IDを復活させない |
| 12 | MemberEligibilityService | UUID resolveMember(MachineIdentity caller, VerifiedCustomerSubject subject) / Eligibility getEligibility(MachineIdentity caller, UUID memberId, EligibilityPurpose purpose) | EC専用resolve、EC/ポイント用途別権限。Member状態とIdP最新資格、自称ID拒否 |
| 13 | MemberEligibilityService | Optional<RegisteredAddress> getRegisteredAddress(MachineIdentity caller, UUID memberId, CheckoutReference checkout) | EC専用、受付済本人の注文に限り、未登録住所を正常結果として扱う |
| 14 | MemberNotificationService | NotificationDestination resolveDestination(MachineIdentity caller, UUID memberId, NotificationPurpose purpose, NotificationId notificationId) | 送信直前の最新メール/同意、目的別scope、退会/処理中/障害で送信抑制 |
| 15 | WithdrawalRecoveryService | void recoverDueWithdrawals(Instant now, int limit) / void recoverAction(WithdrawalId requestId, WithdrawalActionId actionId) | 非公開定期処理/権限限定運用、操作キー照会、結果を永続管理、旧ID再登録分離 |

OwnMemberProfileはMember集約と確認済emailを含むApplication結果（メールをMember/DBにコピーしない）。MemberSearchResult/MemberDetailView は監査・役割別に露出を削るApplication/API結果で、RepositoryがDBからDTOを構築する設計ではない。IdP照会/更新やEC・ポイントの通信はApplication Port / Infrastructure Adapter。外部呼出しをDBトランザクションに含めず状態・版・処理権を短いTXで確定する。現行register/promotionのTX・引数契約を拡張する際にテストと後方互換を明示し、既存初期基盤では未実装の入口を用意しない。認証UC16–20はBFF/Keycloakの責務で、MemberApplicationServiceへトークンのリフレッシュやJWE処理を置かない。

## 4. HTTP API定義

契約は [API定義書一覧](api/member/README.md) と [OpenAPI](api/member.openapi.json) を対応させてレビューする。各pathはSpringの内部表面、ブラウザから直接公開しない。各行の役割・用途はJWT iss/aud/azp/scope検証とApplication Serviceでの本人/機械対象照合の双方を要求。API認可の結果をUIだけで代用しない。

| UC | メソッド・パス | 成功 | 追加条件 |
|--|--|--|--|
| 01/02 | POST /me/registrations | 201 MemberRegistration | Idempotency-Key、種別＋同意＋FULL必須Profile |
| 03 | POST /me/promotion | 200 MemberProfile | If-Match、Idempotency-Key、本会員へ |
| 04 | GET /me | 200 MemberProfile | ETag返却、未登録404をUIで登録導線へ |
| 05/06 | PATCH /me | 200 MemberProfile | If-Match、編集可能項目のみ（DOB/email/statusなし）、同意を独立変更。単一TX/版でprofileとmarketingの同時更新可（両方指定時はサービス内の一操作） |
| 08 | POST /me/withdrawal-requests | 201 WithdrawalDraft | 本人、予備受付番号・期限、まだ退会受付禁止を開始しない |
| 08 | POST /me/withdrawals | 202 WithdrawalStatus / 204 成立 | requestId、If-Match、Idempotency-Key、直近再認証 |
| 08 | GET /me/withdrawals/{requestId} | 200 WithdrawalStatus | 処理中の本人のみ。成立後本人API閉鎖 |
| 09 | POST /admin/members/search | 200 SearchResults | 会員コード完全一致、search権限、監査 |
| 10 | GET /admin/members/{ref}/status | 200 MemberStatus | status権限 |
| 10 | GET /admin/members/{ref} | 200 MemberDetail | detail権限、監査 |
| 11 | POST /admin/members/{ref}/withdrawals | 202 /204 | delegated-withdraw、MFA、If-Match、Idempotency-Key、本人確認案件 |
| 11 | GET /admin/members/{ref}/withdrawals/{requestId} | 200 WithdrawalStatus | inquiry権限、本人確認案件照合・監査 |
| 12 | POST /internal/resolve | 200 ResolvedMember | ECのみ、検証済issuer/subject |
| 12 | POST /internal/eligibility | 200 Eligibility | EC/point別client・用途。資格否定はbusiness code |
| 13 | POST /internal/registered-address | 200 AddressCandidate | checkout.address、本人checkoutの信頼済み参照 |
| 14 | POST /internal/notification-destination | 200 NotificationDestination / 204 送信不可 | order/marketing別scope、通知相関ID・用途。確認待ちは旧確認済み送信先 |

PATCHでname/kana/phone/address/genderとmarketingConsentを同時に指定した場合、MemberProfileServiceに `Member updateOwn(AuthenticatedIdentity, long, MemberPatch)` を公開メソッドとして置き、単一TX/版で状態別にプロフィール・販促履歴を確定する。内部ではプロフィール変更と販促同意の変更を別責務として評価するが、複数ApplicationServiceをControllerが別TXで呼ぶ意味ではない。既存Member.Full.reviseを拡張してDomainが版・状態・生年月日の不変条件を守る。

メール変更/パスワード再認証はKeycloakの承認済フローへBFFで誘導し、会員APIに生パスワードやメールの直接更新経路を置かない。認証・認可エラー、状態競合・版不一致・入力不備・依存障害/結果不明、レート制限を区別し、PIIや生tokenをエラー/ログに載せない。本人の204退会成立と後続削除完了は別段階。詳細認証強度・Keycloak採用設定は#30/#37の実検証で確定する。

## 5. 物理ERD（現状と追加設計を区別）

### 5.1 現行 member DB（V2）

```mermaid
erDiagram
  MEMBERS ||--|| REGISTRATION_CONSENT : has
  MEMBERS ||--|| IDENTITY_LINK : linked
  MEMBERS {
    uuid id PK
    uuid code UK
    bigint version
    text status
    text name
    text kana
    date birth_date
    text phone
    text address
    text gender
  }
  REGISTRATION_CONSENT {
    uuid member_id PK, FK
    text terms_version
    timestamptz accepted_at
    boolean newsletter
    boolean direct_mail
  }
  IDENTITY_LINK {
    text issuer PK
    text subject PK
    uuid member_id UK, FK
  }
```

現行CHECK：code<>id、version>=0、status PROVISIONALならプロフィール全NULL、FULLならname/kana/birth_date/phone/address非NULL（gender nullable）。未登録は行なし。V2にWITHDRAWN状態はまだない。既存SQLのPK/FK/UQにより会員登録と本人対応の一意性を実現する。認証主体・メールは別責務、永続メール列を追加しない。

### 5.2 後続の会員DBターゲット（DDL実装前の設計案）

```mermaid
erDiagram
  MEMBERS ||--|| REGISTRATION_CONSENT : initial_consent
  MEMBERS ||--o| IDENTITY_LINK : active_or_blocked
  MEMBERS ||--o{ MARKETING_CONSENT_HISTORY : revisions
  MEMBERS ||--o{ WITHDRAWAL_REQUEST : requests
  WITHDRAWAL_REQUEST ||--o{ WITHDRAWAL_ACTION : durable_actions
  MEMBERS o|--o{ IDEMPOTENCY_RECORD : result_reference
  MEMBERS ||--o{ MEMBER_AUDIT : audit
  MEMBERS ||--o| RETIRED_IDENTITY : tombstone
  MEMBERS {
    uuid id PK
    uuid code UK
    bigint version
    text status
    text name
    text kana
    date birth_date
    text phone
    text address
    text gender
    timestamptz withdrawn_at
  }
  MARKETING_CONSENT_HISTORY {
    uuid id PK
    uuid member_id FK
    text channel
    boolean granted
    timestamptz changed_at
    bigint member_version
  }
  WITHDRAWAL_REQUEST {
    uuid id PK
    uuid member_id FK
    text status
    text requester_type
    text actor_ref
    text case_ref
    text reason_code
    bigint version
    timestamptz created_at
    timestamptz decided_at
  }
  WITHDRAWAL_ACTION {
    uuid id PK
    uuid request_id FK
    text destination
    text operation
    text status
    int attempts
    timestamptz next_attempt_at
    uuid lease_id
    timestamptz lease_until
    text error_code
  }
  IDEMPOTENCY_RECORD {
    text actor_scope_hash PK
    text operation PK
    text key_hash PK
    text request_digest
    uuid member_id FK
    uuid result_ref
    text status
    timestamptz expires_at
  }
  MEMBER_AUDIT {
    uuid id PK
    uuid member_id FK
    text actor_ref
    text operation
    text case_ref
    text outcome
    timestamptz occurred_at
  }
  RETIRED_IDENTITY {
    uuid member_id PK, FK
    text issuer_subject_hash UK
    timestamptz expires_at
  }
  REGISTRATION_CONSENT {
    uuid member_id PK, FK
    text terms_version
    timestamptz accepted_at
    boolean newsletter
    boolean direct_mail
  }
  IDENTITY_LINK {
    text issuer PK
    text subject PK
    uuid member_id UK, FK
  }
```

同一サービス内FKのみ。以下のNULL・一意/索引・CHECKがERDを補完し、厳密DDLはレビュー後にmigrationで実装する。

| テーブル | 欄/変更、制約・索引 |
|---|---|
| members | status IN(PROVISIONAL,FULL,WITHDRAWN)。WITHDRAWNならプロフィール全NULL、withdrawn_at非NULL、activeはwithdrawn_at NULL。codeは内部再払い出し防止の既存UUIDを保持し外部利用/検索・表示は無効（保持必要性・鍵付き照合値置換の可否はレビュー論点）。version実更新のたび+1。 |
| registration_consent | 規約同意日時/versionを初期履歴として固定。newsletter/direct_mailは現在値、変更履歴追記と会員版更新と同一TX。退会時両方false。 |
| marketing_consent_history | UUID PK、member_id FK、channel enum、granted、changed_at、member_versionは必須。UNIQUE(member_id,channel,member_version)、INDEX(member_id,changed_at)。 |
| identity_link | issuer/subject PK、member_id UNIQUE/FK。退会時から利用拒否（members.status を根拠）、IdP削除まで拒否専用対応を隔離後に行削除。 |
| retired_identity | IdP削除確認後、元issuer/subjectの**鍵付きHMAC照合値** UNIQUE、旧対応と削除禁止期間を管理。生subjectの二重保管不可。原子的な登録/退会と照合、少なくとも旧token有効期限・登録リトライ・進行中要求が消えるまで保持。 |
| idempotency_record | actor_scope_hash/operation/key_hash複合PK、request_digestは鍵付きダイジェスト、status、expires_at非NULL。member_id/result_refは作成前や非成功時Nullable。入力PII/応答本文を保管しない。 |
| withdrawal_request | requestId PK、member_id FK、status DRAFT/PREPARING/ABORTING/REJECTED/COMMITTED等、版/申請区分必須。ACTIVE状態PREPARING/ABORTINGに会員別部分UNIQUE。DRAFT自体は保留を開始しない。代理case_ref/reason_code必須、本人はNULL可。元成功は上書きしない。 |
| withdrawal_action | UNIQUE(request_id,destination,operation)、attempts>=0、status・next_attempt_at、処理権leaseは両NULLまたは両非NULL。INDEX(status,next_attempt_at)。外部応答・PII/トークンは保存しない。 |
| member_audit | 追記のみ、member_id FK、actor_ref・operation・outcome・occurred_at NOT NULL、case_refは目的によって必須。INDEX(member_id,occurred_at)、INDEX(case_ref)。本人確認書類/元PII/アクセスtokenを複製しない。 |

既存withdrawalのprepare/commit/abort契約に加え #17でポイント準備・精算との整合、#18でEC注文配送PIIの退会済みAND当該取引完了90日・保全なしの自動マスク。退会成立時にMember PII・marketing同意・旧IdentityLinkによる利用を停止する。EC/ポイントのprepareを同一requestIdで確認後、会員のWITHDRAWN/PIIマスク・監査・宛先後処理を同一TX確定。IdP/account削除、旧セッション失効・EC保存配送先/PSP保存手段解除、ポイント精算は各専用M2Mを使う。旧ID・旧requestIdで再送、メールで対象を検索しない。別DB間の外部参照はUUID/stringでありDB横断FKなし。IdP詳細テーブルには直接SQLを発行しない。

### 5.3 認証BFF DB（現行001〜004を各専用DBに適用）

```mermaid
erDiagram
  AUTH_SESSIONS {
    text reference_hash PK
    text issuer
    text subject
    text identity_session
    text key_id
    text encrypted_tokens
    int generation
    timestamptz access_expires_at
    timestamptz absolute_expires_at
    timestamptz idle_expires_at
    uuid refresh_claim
    timestamptz refresh_deadline
    timestamptz revoked_at
    bigint session_epoch
  }
  AUTH_LOGOUT_EVENTS {
    text issuer PK
    text jti_hash PK
    text event_hash
    text identity_session
    text subject
    bigint issued_at
    timestamptz expires_at
  }
  AUTH_SESSION_GATE {
    boolean singleton PK
    boolean accepting
    bigint epoch
    timestamptz server_started_at
    bigint authenticated_after
  }
```

現行索引 auth_sessions(issuer,subject), (issuer,identity_session)、logout_events(issuer,identity_session), (issuer,subject,issued_at)。hash長64、世代非負、idle<=absolute、刷新claim/deadlineの対、ログアウトイベントはsid/subいずれか必須、gateのsingleton true・epoch>0。各Next.js BFF専用DB/ロール/暗号鍵、Keycloak本体DBと会員DBから独立。セッション参照とトークン暗号化を区別、KeycloakのJWT/ID tokenや生セッション秘密をブラウザ・業務Domainに渡さない。現行ストア#65の試験・#30の実Keycloak試験を接続し、Auth.js v5公開/更新/ログアウト/失効、設定変更時issuer不一致のHTTP送信禁止、iat/exp検証を基準とする。Recoveryの障害復旧ゲートはリセット前世代を再開しない。

## 6. 実装粒度・レビュー時の見方

- #31 本人登録・照会・更新・同意/昇格（UC01–06）。登録の原子性/冪等性、Profile不変条件、401/403/409/412、DTO/Domain境界。
- #32 メール変更・通知（UC07/14）、Keycloak正本、メール未確認/旧送信先誤用拒否。
- #33 主体解決/資格/住所、EC側購入受付・退会競合（UC12/13とUC08/11）。EC契約は#16と合わせて検証。
- #34/#35 退会・再登録・回復（UC08/15、#17/#18実サービス連携まで公開しない）。
- #38/#39 管理検索・状態/詳細・代理退会（UC09/10/11）、本人確認案件と認可/監査。
- #30/#37 BFF認証UC16–20、既存の小粒修正は継続可、公開ルート・後続業務契約の実装は本設計PO承認後。 
- 本書とOpenAPIの対応を確認し、設計レビューでエンドポイント過不足・ApplicationService粒度/シグネチャ・ERDの制約/NULL/監査・退会時の外部競合を確認してから実装する。レビュー時の重要な設計変更は元合意との差分をPOに示す。#17ポイント、#18退会後対応、#19イベント最終設計が確定したらリンクを更新する。
