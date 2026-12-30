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

会員基盤の中のサブジェクト（箱）をApplicationServiceクラスに対応させる。業務Domain単位で凝集し、アクター・HTTP操作・単独UCごとにクラスを分けない。顧客/従業員は各BFF、機械主体は閉域M2Mを使用。

```mermaid
flowchart LR
  U["顧客（確認済み未登録・仮・本）"]
  S["会員管理従業員"]
  EC["ECバック"]
  PT["ポイント基盤"]
  NM["通知送信担当"]
  JOB["後処理担当"]
  subgraph MB["会員基盤"]
    subgraph RS["会員登録サービス / RegistrationService"]
      U01(["UC01 仮登録"])
      U02(["UC02 直接本登録"])
      U03(["UC03 本会員昇格"])
    end
    subgraph MS["会員サービス / MemberService"]
      U04(["UC04 本人照会"])
      U05(["UC05 プロフィール変更"])
      U06(["UC06 同意変更"])
      U07(["UC07 確認済メール取得"])
      U09(["UC09 会員検索"])
      U10(["UC10 状態／詳細照会"])
      U12B(["UC12b 資格照会"])
      U13(["UC13 登録住所参照"])
      U14(["UC14 通知宛先取得"])
    end
    subgraph IS["会員認証関連サービス / MemberIdentityService"]
      U12A(["UC12a 認証主体に対応する会員ID照会"])
    end
    subgraph WS["退会依頼サービス / WithdrawalService"]
      U08(["UC08 本人退会依頼作成・確定・照会"])
      U11(["UC11 代理退会依頼作成・確定・照会"])
      U15(["UC15 退会後処理・失敗回復"])
    end
  end
  U --> U01 & U02 & U03 & U04 & U05 & U06 & U07 & U08
  S --> U09 & U10 & U11
  EC --> U12A & U12B & U13
  PT --> U12B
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

Domain集約の責務に凝集し、単なるCRUD/アクター/ユースケースの違いではクラスを増やさない。既存RegistrationServiceはMemberとIdentityLinkの新規登録・昇格の承認済み原子的処理を継続するため保持。MemberServiceはMemberの照会・変更・資格・関連情報を一つにまとめる。MemberIdentityServiceは独立IdentityLink集約、WithdrawalServiceは退会依頼・各基盤間調整という独立業務集約。FatServiceが具体的な保守問題になった場合のみ分割を検討。

ControllerがAPIのRequest/Responseに変換し、ApplicationService・Repositoryは原則DomainのMember、IdentityLink、WithdrawalRequest、値オブジェクト等を扱う。検索結果専用Application DTOやViewを増やさない。マスク/許可viewの応答形、HTTPステータス・ヘッダはControllerの責務。Domainオブジェクトの直接JSON化は禁止。認可・対象照合・監査はApplicationServiceでも実施し、Controllerは許可viewのみを構築する。Caller/actorは検証済みセキュリティコンテキスト（本文/query由来の自称主体不可）。外部通信はApplication Port / Adapter、DBトランザクションには含めない。

| UC | クラス | メソッド署名案 | 責務・境界 |
|---|---|---|---|
| 01 | RegistrationService（既存拡張） | Member.Provisional registerProvisional(AuthenticatedIdentity identity, RegistrationConsentInput consent, IdempotencyKey key) | IdP現在有効・メール確認、Member/IdentityLink/同意/冪等結果を同一TX |
| 02 | 同上 | Member.Full registerFull(AuthenticatedIdentity identity, RegistrationConsentInput consent, Profile profile, IdempotencyKey key) | 直接本登録、必須profile |
| 03 | 同上 | Member.Full promote(AuthenticatedIdentity identity, UUID memberId, long expectedVersion, Profile profile, IdempotencyKey key) | 仮会員本人、元ID/code保持、版・受付競合 |
| 04/09 | MemberService | List<Member> findMembers(Actor actor, MemberCriteria criteria) | 顧客は本人のみ、スタッフは会員コード完全一致・対象範囲。検索監査・退会済み除外。RepositoryもMemberを返す |
| 04/10 | 同上 | Member getMember(Actor actor, UUID memberId, MemberView view) | 本人/スタッフの対象とview別権限。退会済みはスタッフ限定 |
| 05/06 | 同上 | Member updateMember(AuthenticatedIdentity identity, UUID memberId, long expectedVersion, MemberPatch input, IdempotencyKey key) | 本会員プロフィール/仮本同意、DOB不変。両方指定は同一TX |
| 07/10 | 同上 | Optional<VerifiedEmail> getVerifiedEmail(Actor actor, UUID memberId) | DETAIL権限/本人照合、メールはIdP正本。確認完了まで旧メール |
| 08/11 | WithdrawalService | WithdrawalRequest createRequest(Actor actor, UUID memberId, long expectedMemberVersion, Optional<DelegationCase> delegation, IdempotencyKey key) / WithdrawalRequest confirmRequest(Actor actor, UUID memberId, WithdrawalId requestId, long expectedRequestVersion, IdempotencyKey key) / WithdrawalRequest getRequest(Actor actor, UUID memberId, WithdrawalId requestId, Optional<CaseReference> caseRef) | 退会依頼の状態・版、本人/代理・案件固定、直近再認証/MFA、他人拒否、準備/確定/中止・外部処理回復 |
| 12a | MemberIdentityService | Optional<MemberIdentityLink> findIdentityLink(MachineIdentity actor, VerifiedCustomerSubject subject) | EC専用用途。独立IdentityLink集約から有効な会員IDを解決、退会時拒否 |
| 12b | MemberService | Eligibility getEligibility(MachineIdentity actor, UUID memberId, EligibilityPurpose purpose) | 会員状態とIdP最新資格、用途別権限、Domainの資格判定 |
| 13 | 同上 | Optional<RegisteredAddress> getRegisteredAddress(MachineIdentity actor, UUID memberId, CheckoutReference checkout) | EC専用・受付済本人の注文に限定 |
| 14 | 同上 | Optional<VerifiedEmail> getNotificationDestination(MachineIdentity actor, UUID memberId, NotificationPurpose purpose, NotificationId notificationId) | 確認済メール/同意、用途限定、退会中/障害時の送信抑制 |
| 15 | WithdrawalService | void recoverDueWithdrawals(Instant now, int limit) / void recoverAction(WithdrawalId requestId, WithdrawalActionId actionId) | 非公開定期/限定運用、操作キー照会、状態永続管理、旧ID再登録分離 |

MemberViewは閲覧範囲の認可条件、MemberCriteriaは完全一致・本人対象の条件型であり表示用DTOではない。Actorは検証済み顧客/スタッフ/機械主体の型を総称する。メールは会員Domain/DBに複製せず、必要なviewだけ正本から取得してControllerで応答に組み立てる。検索/照会用のApplication返却DTOは作らない。登録・更新・退会はTXで一貫性を確保し、外部通信は短いTXと永続状態で調整。UC16–20・UC07のメール変更フローはBFF/Keycloakの責務で、会員ApplicationServiceにトークン/JWE処理を置かない。

## 4. HTTP API定義

[API定義書一覧](api/member/README.md) と [OpenAPI](api/member.openapi.json) を対応させる。[Microsoft RESTful Web API設計](https://learn.microsoft.com/ja-jp/azure/architecture/best-practices/api-design) を参考に、名詞・コレクションとHTTPメソッドで統一する。/admin・/internal・動作別パスは分けない。顧客、従業員、M2Mは同じSpringの閉域APIでも用途ごとに許可audience/issuer/client/role/scope・本人/対象を検証。BFFの分離・ネットワーク境界は維持。認可はURL接頭辞やUI非表示に依存しない。

| UC | メソッド・パス | 成功 | 追加条件 |
|--|--|--|--|
| 01/02 | POST /members | 201 MemberRegistration | Idempotency-Key、kindで本/仮の形式を振分け、Location/ETag |
| 04/09 | GET /members | 200 Member一覧（最大1件） | 顧客本人のみ（未登録は空）、スタッフmemberCode完全一致必須、最小項目、退会済み検索不可 |
| 04/10 | GET /members/{memberId} | 200 MemberのSTATUS/DETAIL表現 | view別権限＆対象照合、ETag、IdPメールはDETAILのみ |
| 03/05/06 | PATCH /members/{memberId} | 200 DETAIL | If-Match、Idempotency-Key、status=FULL＋必須Profileなら昇格、通常編集はstatus/DOB/emailなし。両形式は排他 |
| 08/11 | POST /members/{memberId}/withdrawal-requests | 201 WithdrawalDraft | DRAFT作成、対象会員版・本人/代理案件を固定、利用封鎖なし、Location/ETag |
| 08/11 | PATCH /members/{memberId}/withdrawal-requests/{requestId} | 202 WithdrawalStatus / 204 成立 | DRAFT→PREPARINGへの意思確定、依頼版If-Match、固定会員版も照合、キー、本人直近再認証/代理MFA |
| 08/11 | GET /members/{memberId}/withdrawal-requests/{requestId} | 200 WithdrawalStatus | 対象・依頼・本人/代理案件照合、ETag |
| 12a | GET /member-identities?issuer=...&subject=... | 200 対応会員ID一覧（最大1件） | EC専用、実際に検証済みのissuer/subject、queryをアクセス/監視ログに記録しない |
| 12b | GET /members/{memberId}/eligibility?purpose=... | 200 Eligibility | EC/point別client・用途、業務拒否と依存障害を区別 |
| 13 | GET /members/{memberId}/registered-address?checkoutId=... | 200 AddressCandidate | checkout.address、信頼済み受付参照と本人照合 |
| 14 | GET /members/{memberId}/notification-destination?purpose=...&notificationId=... | 200 NotificationDestination / 204 送信不可 | order/marketing別scope、送信直前に用途/同意/確認済み宛先 |

内部memberIdはBFFのサーバー側で使用（会員向け表示コードとは別、ブラウザへ内部IDを公開しない）。GET /membersでは本人トークンの主体から解決、スタッフ検索は会員コード完全一致、M2MのIdentityLink参照は用途限定のverified issuer/subject。クエリを含むURL/PIIをアクセスログ・監視で記録しない。GETは副作用なし（認可・監査ログのみ）、POST作成はLocation、PATCHは対象の限定的状態変更。退会は非同期調整・監査が必要な退会依頼リソースとして表現し、会員を物理DELETEしない。本人退会成立後の旧セッションは失効。通常編集と昇格は形式を排他にして権限を変える。HTTP DTOはController内のみ、DomainへのAPI依存なし。

メール変更/パスワード再認証はKeycloakの承認済フローへBFFで誘導し、生パスワード/メールの直接更新経路を置かない。認証・認可、版不一致、状態競合、入力不備、依存障害、レート制限を区別。会員/退会依頼のIf-Matchはそれぞれ更新するリソースの版。DRAFTの会員版と確定時の版相違は409、依頼版不一致は412。PII/生tokenをエラー・ログに載せない。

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
    bigint expected_member_version
    timestamptz created_at
    timestamptz expires_at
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
| withdrawal_request | requestId PK、member_id FK、status DRAFT/PREPARING/ABORTING/REJECTED/COMMITTED等、依頼版・作成時の対象会員版・申請区分・DRAFT有効期限を保持。確定時に依頼と対象会員双方の版を照合。ACTIVE状態PREPARING/ABORTINGに会員別部分UNIQUE。DRAFT自体は保留を開始しない。代理case_ref/reason_code必須、本人はNULL可。元成功は上書きしない。 |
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
