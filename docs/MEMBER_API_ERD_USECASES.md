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

この文書は#14のAPIパス・クラス・メソッドの初期案を更新する。会員の業務ルール・退会後マスク・認証境界の合意は維持する。

## 2. ユースケース図

会員基盤の中のサブジェクト（箱）をApplicationServiceクラスに対応させる。業務Domain単位で凝集し、アクター・HTTP操作・単独UCごとにクラスを分けない。顧客/従業員は各BFF、機械主体は閉域M2Mを使用。

```mermaid
flowchart LR
  U["顧客（確認済み未登録・仮・本）"]
  S["会員管理従業員"]
  EC["ECバック"]
  PT["ポイント基盤"]
  JOB["後処理担当"]
  subgraph MB["会員基盤"]
    subgraph RS["会員登録サービス / MemberRegistrationApplicationService"]
      U01(["UC01 仮登録"])
      U02(["UC02 直接本登録"])
      U03(["UC03 本会員昇格"])
    end
    subgraph MS["会員サービス / MemberApplicationService"]
      U04(["UC04 本人照会"])
      U05(["UC05 プロフィール変更"])
      U06(["UC06 同意変更"])
      U07(["UC07 確認済メール取得"])
      U09(["UC09 会員検索"])
      U10(["UC10 状態／詳細照会"])
      U12B(["UC12b 資格照会"])
      U13(["UC13 登録住所参照（本人照会）"])
    end
    subgraph IS["会員認証関連サービス / MemberIdentityApplicationService"]
      U12A(["UC12a 認証主体に対応する会員ID照会"])
    end
    subgraph WS["退会依頼サービス / MemberWithdrawalApplicationService"]
      U08(["UC08 本人退会・処理照会"])
      U11(["UC11 代理退会・処理照会"])
      U15(["UC15 退会後処理・失敗回復"])
    end
  end
  U --> U01 & U02 & U03 & U04 & U05 & U06 & U07 & U08
  S --> U09 & U10 & U11
  EC --> U12A & U12B
  U --> U13
  PT --> U12B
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

Domain集約単位で凝集し、UC/CRUD/アクターごとにクラスを増やさない。既存RegistrationServiceの登録・昇格責務は MemberRegistrationApplicationService に命名変更する（既存実装のrenameは#31）。MemberApplicationServiceはMember、MemberIdentityApplicationServiceは独立IdentityLink集約、MemberWithdrawalApplicationServiceは退会処理・その独立状態を管理する。DomainServiceとは名前で区別する。FatServiceが具体的な問題になった時のみ分割する。

ApplicationServiceの全外部公開メソッドはSpring Method Security（例 `@PreAuthorize`）で認可する。認証済み主体はApplicationService内部で信頼できるSecurityContextから取得（テスト可能な認証コンテキストへのアクセスを介してもよい）。ControllerからActor/AuthenticatedIdentity/MemberViewを受け渡す設計にしない。Domain ModelはSpring/JWTに非依存。認可式で本人、スタッフ権限・対象範囲、機械client・用途を判定し、現在の会員状態や退会競合等はDomain・TX境界で検証する。過去token/任意memberIdを認可しない。

| UC | クラス | Javaメソッド署名案 | 認可・責務 |
|---|---|---|---|
| 01 | MemberRegistrationApplicationService | Member.Provisional register(Consent consent, IdempotencyKey idempotencyKey) | 認証済み未登録本人、IdPメール確認、規約版、Member+IdentityLink同一TX |
| 02 | 同上 | Member.Full register(Consent consent, Profile profile, IdempotencyKey idempotencyKey) | 直接本登録の必須profile、同一POST本文型によるオーバーロード |
| 03 | 同上 | Member.Full promote(Member.Full member, long expectedVersion, IdempotencyKey idempotencyKey) | 仮会員本人、`member.read` AND `member.promote`、元ID/codeを保持し会員版を照合、Domainのpromoteを使用 |
| 04/09 | MemberApplicationService | Page<Member> search(MemberCode memberCode, MemberStatus memberStatus, Pageable pageable) | 顧客は本人だけ、従業員は認可範囲＋任意検索条件。null/未指定の条件は絞込なし。Criteria DTOなし |
| 04/10/13 | 同上 | Member lookup(UUID memberId) | 本人または権限ある従業員の照会、対象確認・監査。登録住所もこの本人照会の結果からBFFが候補表示 |
| 05/06 | 同上 | Member update(Member member, long expectedVersion, IdempotencyKey idempotencyKey) | 本人のみ、`member.read` AND `member.edit`、プロフィール/販促同意をまとめて同一TX。ID/code/status/DOB等の不変項目をService/Domainで再確認 |
| 07/10 | 同上 | Optional<VerifiedEmail> lookupVerifiedEmail(UUID memberId) | 本人/個人情報閲覧権限のある従業員のみ。IdP正本から現在の確認済み値 |
| 08/11 | MemberWithdrawalApplicationService | WithdrawalRequest withdraw(UUID memberId, long expectedVersion, IdempotencyKey idempotencyKey) / WithdrawalRequest withdraw(UUID memberId, long expectedVersion, IdempotencyKey idempotencyKey, DelegationCase delegation) / WithdrawalRequest lookup(UUID memberId, WithdrawalId withdrawalId, Optional<CaseReference> caseReference) | 本人・代理のオーバーロード、直近再認証/MFA、案件照合、承認制でなく意思確定時に退会、未完了取引/競合、永続処理状態 |
| 12a | MemberIdentityApplicationService | Optional<MemberIdentityLink> lookup(VerifiedCustomerSubject verifiedCustomerSubject) | EC M2M用途限定、検証済み顧客token由来のissuer/subject、退会済み拒否 |
| 12b | MemberApplicationService | MemberEligibility lookupEligibility(UUID memberId) | EC/point用途別機械権限、会員IDで識別する資格Domainモデル。状態とIdP最新資格から算出 |
| 15 | MemberWithdrawalApplicationService | void recoverDueWithdrawals(Instant currentTime, int maxRequests) / void recoverAction(WithdrawalId withdrawalId, WithdrawalActionId actionId) | 内部定期処理/限定運用権限、永続操作キーによる回復、旧ID再登録分離 |

検索はPage<Member>、単一照会・更新はMember、RepositoryもDomainを返す。検索条件が少数なので個々の直接引数。Javaでは不要なget接頭辞、クラス名で明らかな対象名を繰り返さない。JSONのAPI表現とDomainはControllerで変換するが、ユースケース別の表示用Application/Repository DTOを増やさない。通常のオーバーフェッチ（画面表示に不要な情報）は各BFFで整える。ただしスタッフのPII閲覧権限をAPI側で検証し、権限のないスタッフ・機械に個人情報は送信しない。認可済みメソッドの結果をControllerで許可範囲にマッピングする（単なるUI非表示に依存しない）。メールは会員Domain/DBへ複製しない。 

PATCHはJSON Merge Patch（RFC 7396、Content-Type: application/merge-patch+json）。Controllerが認可済みの現在Member表現に適用し、許可フィールド・型/必須を検証して修正候補Memberに変換。ApplicationServiceはMemberを受け取り、DBロック下で現在値/版/所有者/不変項目を再照合する（成功再送と新規版照合の順序は下記#31冪等結果契約）。Bodyで内部ID・会員コード・メール・DOBを書き換えない。昇格時だけstatus=FULLと必須Profileを許可し、既存ID/codeを維持。省略は変更なし、gender:nullは削除（未回答）、必須項目nullは422。販促同意の変更も同じTX。PATCH専用Application DTOは追加しない。既存の実際のPATCH requestBodyが参照する `MemberMergePatch` の `consent`（販促同意）を維持する。未参照の旧 `MemberPatch` schema（`marketingConsent`）のみを削除し、使用中の `ProfilePatch`・`MarketingPatch` とAPI項目名は変更しない。

## 4. HTTP API定義

[API定義書一覧](api/member/README.md) と [OpenAPI](api/member.openapi.json) を同期する。[Microsoft RESTful Web API設計](https://learn.microsoft.com/ja-jp/azure/architecture/best-practices/api-design) に倣いリソースの名詞・コレクションとHTTP verbで統一。役割接頭辞なし、Spring Method Securityを用いる。顧客・従業員・M2Mのissuer/audience/client/roles/scope/対象確認を維持し、Springはブラウザから直接公開しない。

| UC | メソッド・パス | 成功 | 追加条件 |
|--|--|--|--|
| 01/02 | POST /members | 201 Member | Idempotency-Key、仮はconsentのみ、本はconsent＋Profile（oneOf、Controller 1入口からregisterオーバーロード）、Location/ETag |
| 04/09 | GET /members?memberCode=…&status=…&page=0&size=20 | 200 Memberのページ | 顧客は本人範囲のみ。従業員は認可範囲の複数検索、任意条件、ページング最大100、退会済み一覧除外 |
| 04/10/13 | GET /members/{memberId} | 200 Member | 対象認可、ETag、PII閲覧許可範囲。本人登録住所はBFFで配送先候補化 |
| 03/05/06 | PATCH /members/{memberId} | 200 Member | JSON Merge Patch、If-Match・同一操作キー、昇格/更新の本文形式を排他に。`member.read` AND (`member.promote`（昇格） OR `member.edit`（編集）) |
| 08/11 | DELETE /members/{memberId} | 204 成立 / 202 調整中 | 退会は承認申請ではない。If-Match・同一操作キー、直近再認証/代理MFA・案件参照/理由ヘッダ（代理のみ必須）。未完了取引409、202ならLocation |
| 08/11 | GET /members/{memberId}/withdrawal-requests/{requestId} | 200 WithdrawalStatus | 202で返した処理状態を照会。本人/代理対象・案件、ETag、成立後は旧本人資格失効 |
| 12a | GET /member-identities?issuer=…&subject=… | 200 対応会員ID一覧（最大1件） | EC専用、実際に検証済みissuer/subject、queryをアクセス/監視ログに記録しない |
| 12b | GET /member-eligibilities/{memberId} | 200 MemberEligibility | EC/point間の最新資格照会。会員IDを識別子とする別の業務リソース。BFFに判断を委譲せず、PII不要 |

POSTのRequestBodyは仮登録にProfileなし、本登録に必須Profileありの排他型（同じpath・method・content-typeなのでSpring Controllerは1入口）。一覧/単体のMember応答は同一の表現、ページ情報のみ外に付加。通常の画面表示用整形はBFFで行う。内部IDはBFFサーバー側のみ利用、画面表示用memberCodeとは別。従業員検索条件はquery、page=0/size=20既定、size上限100、安定順（memberId）。検索可/PII閲覧可は別の認可、権限のない経路にPIIを出力しない。

退会ボタン画面で注意喚起・意思確認を行い、DELETEで直接退会処理に入る。論理削除・旧資格遮断・マスクであり物理DELETEではない。別途の申請作成や審査は不要、内部のWithdrawalRequestは分散処理/障害回復・監査・冪等性のために作る。未完了取引があれば409、未確定障害は202/503を区別、完了は204。代理退会は本人確認済み案件と理由、MFAを必須にし、通常の制約を迂回しない。DELETEのBodyは使わない。#14で合意した応答喪失時の受付番号は、最終意思確認前にBFFが暗号学的に安全なUUIDを生成・表示し、DELETEのIdempotency-Key兼requestIdとして使用する。会員基盤は受付時に操作主体/対象に固定し、同一キー別入力・別主体による照会を拒否する。番号だけの匿名照会は設けない。 
資格は会員IDを識別子とする1:1のMemberEligibility業務モデル（memberId, purchaseAllowed, pointEarnAllowed, pointRedeemAllowed, memberVersion）。会員状態・退会調整・IdP有効/確認状態から都度算出し、別DBテーブルを作らない。仮は購入/付与可・利用不可、本は全可、退会調整中/退会済み/主体無効は全不可。未登録IDは404、依存不通は503。EC/ポイントにはこの非PIIリソースだけを許可し、商品・在庫・残高判定は各基盤の責務。配送先候補はBFFが通常会員照会で住所を取得するため専用住所APIは設けない。注文/販促メール送信ワーカーは初期デモの明示スコープ外とし、通知宛先専用HTTP APIを今回設けない。#32はメール確認・変更と確認済宛先/販促同意を参照するモック試験まで（実送信は後続）。メール変更/再認証はKeycloak、会員APIで生パスワードやメールを変更しない。PII・query・JWTをログに載せない。

### UC08/11 退会処理レスポンスの見直し（#250・PO確認済み）

`WithdrawalStatus` は未実装の退会処理Domain `WithdrawalRequest` のうち、現在の本人または案件照合済みの担当スタッフに開示できる業務状態の認可済みHTTP表現。独立した別業務モデルは作らない。DELETEの202とGETの200に同じ表現を用い、処理状態（会員区分とは別）・依頼ID・依頼版に加え、ERDの所属 `memberId`（認可済みpathの会員IDと一致）、依頼作成時刻 `createdAt`（不変）、最終結果の確定時刻 `decidedAt`、処理の依頼者種別 `requesterType` を返す。memberIdは従来どおりBFF内部で利用し、ブラウザへ露出しない。

PO確認済み：`requesterType` は本人を `SELF`、本人確認済み代理を `DELEGATED` とする（認証済み操作からサーバーが確定）。`decidedAt` はPREPARING/ABORTING（処理未完了）の間はnull、COMMITTED/REJECTEDで最終結果が確定した時刻を一度保存する。COMMITTEDは会員原簿の退会成立TX、REJECTEDは必要なabort確認後の最終却下であり、外部後処理完了時刻ではない。中止決定とabort完了が分かれるため、ABORTING開始時刻とは区別する。現ERDに `updated_at` がなく、作成・決定時刻や後処理の日時は最終更新時刻と同義でないため、`updatedAt` は新HTTP表現から除く。現在の依頼版・ETagを状態変化の照合に利用し、後処理時刻や現在時刻から見かけ上の更新時刻を作らない。別途状態変更時刻が業務上必要ならDomain/DB変更を別途設計・承認する。

既存の任意 `reasonCode` は開示可能な安全な業務理由区分のみ（非該当または開示できなければ省略）。代理退会の入力理由・窓口案件・担当者参照やPIIをそのまま返さず、actorRef/caseRef、本人確認資料、認証主体、生キー/ハッシュ、後処理内部情報は非公開。`expectedMemberVersion` は開始時のIf-Match照合に用いる内部の会員版であり、処理状態の依頼版ではないため返さない。既存の本人資格・対象・案件・用途照合・退会成立後の旧本人アクセス停止、DELETE入力/204無本文/202 Location、GET認可/ETag、UC署名、物理ERD・DBは変更しない。本候補のHTTPレスポンス変更はPO承認後に適用する。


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
  members ||--|| registration_consents : initial_consent
  members ||--o| identity_links : active_or_blocked
  members ||--o{ marketing_consent_histories : revisions
  members ||--o{ withdrawal_requests : requests
  withdrawal_requests ||--o{ withdrawal_actions : durable_actions
  members o|--o{ idempotency_records : result_reference
  members ||--o{ member_audits : audit
  members ||--o| retired_identities : tombstone
  members {
    uuid id PK
    uuid code UK
    bigint version
    varchar(16) status
    varchar(100) name
    varchar(100) kana
    date birth_date
    varchar(32) phone
    varchar(500) address
    varchar(32) gender
    timestamptz withdrawn_at
  }
  marketing_consent_histories {
    uuid id PK
    uuid member_id FK
    varchar(16) channel
    boolean granted
    timestamptz changed_at
    bigint member_version
  }
  withdrawal_requests {
    uuid id PK
    uuid member_id FK
    varchar(16) status
    varchar(16) requester_type
    varchar(255) actor_ref
    varchar(100) case_ref
    varchar(64) reason_code
    bigint version
    bigint expected_member_version
    timestamptz created_at
    timestamptz decided_at
  }
  withdrawal_actions {
    uuid id PK
    uuid request_id FK
    varchar(32) destination
    varchar(64) operation
    varchar(32) status
    int attempts
    timestamptz next_attempt_at
    uuid lease_id
    timestamptz lease_until
    varchar(64) error_code
  }
  idempotency_records {
    varchar(64) actor_scope_hash PK
    varchar(64) operation PK
    varchar(64) key_hash PK
    varchar(64) request_digest
    varchar(32) hash_key_version
    uuid member_id FK
    uuid result_ref
    bigint result_version
    varchar(32) status
    timestamptz expires_at
  }
  member_audits {
    uuid id PK
    uuid member_id FK
    varchar(255) actor_ref
    varchar(64) operation
    varchar(100) case_ref
    varchar(32) outcome
    timestamptz occurred_at
  }
  retired_identities {
    uuid member_id PK, FK
    varchar(64) issuer_subject_hash UK
    timestamptz expires_at
  }
  registration_consents {
    uuid member_id PK, FK
    varchar(64) terms_version
    timestamptz accepted_at
    boolean newsletter
    boolean direct_mail
  }
  identity_links {
    varchar(255) issuer PK
    varchar(255) subject PK
    uuid member_id UK, FK
  }
```

同一サービス内FKのみ。以下のNULL・一意/索引・CHECKがERDを補完し、厳密DDLはレビュー後にmigrationで実装する。

| テーブル | 欄/変更、制約・索引 |
|---|---|
| members | status IN(PROVISIONAL,FULL,WITHDRAWN)。WITHDRAWNならプロフィール全NULL、withdrawn_at非NULL、activeはwithdrawn_at NULL。codeは内部再払い出し防止の既存UUIDを保持し外部利用/検索・表示は無効（保持必要性・鍵付き照合値置換の可否はレビュー論点）。version実更新のたび+1。 |
| registration_consents | 規約同意日時/versionを初期履歴として固定。newsletter/direct_mailは現在値、変更履歴追記と会員版更新と同一TX。退会時両方false。 |
| marketing_consent_histories | UUID PK、member_id FK、channel enum、granted、changed_at、member_versionは必須。UNIQUE(member_id,channel,member_version)、INDEX(member_id,changed_at)。 |
| identity_links | issuer/subject PK、member_id UNIQUE/FK。退会時から利用拒否（members.status を根拠）、IdP削除まで拒否専用対応を隔離後に行削除。 |
| retired_identities | IdP削除確認後、元issuer/subjectの**鍵付きHMAC照合値** UNIQUE、旧対応と削除禁止期間を管理。生subjectの二重保管不可。原子的な登録/退会と照合、少なくとも旧token有効期限・登録リトライ・進行中要求が消えるまで保持。 |
| idempotency_records | actor_scope_hash/operation/key_hash複合PK、request_digestは鍵付きダイジェスト、hash_key_version/status/expires_at非NULL。V4のREGISTER/PROMOTE/UPDATEではSUCCEEDEDのみ、member_id=result_ref（会員PK）、result_version>=0を同一TXで必須にする。他操作・非成功状態は将来の別設計で拡張する。入力PII/応答本文を保管しない。 |
| withdrawal_requests | requestId PK、member_id FK、status PREPARING/ABORTING/REJECTED/COMMITTED、依頼版・DELETE時の対象会員版・操作区分を保持。会員版の照合と退会処理レコード開始を同一TXで行う。ACTIVE状態PREPARING/ABORTINGに会員別部分UNIQUE。DRAFTは作成しない。代理case_ref/reason_code必須、本人はNULL可。元成功は上書きしない。 |
| withdrawal_actions | UNIQUE(request_id,destination,operation)、attempts>=0、status・next_attempt_at、処理権leaseは両NULLまたは両非NULL。INDEX(status,next_attempt_at)。外部応答・PII/トークンは保存しない。 |
| member_audits | 追記のみ、member_id FK、actor_ref・operation・outcome・occurred_at NOT NULL、case_refは目的によって必須。INDEX(member_id,occurred_at)、INDEX(case_ref)。本人確認書類/元PII/アクセスtokenを複製しない。 |

既存withdrawalのprepare/commit/abort契約に加え #17でポイント準備・精算との整合、#18でEC注文配送PIIの退会済みAND当該取引完了90日・保全なしの自動マスク。退会成立時にMember PII・marketing同意・旧IdentityLinkによる利用を停止する。EC/ポイントのprepareを同一requestIdで確認後、会員のWITHDRAWN/PIIマスク・監査・宛先後処理を同一TX確定。IdP/account削除、旧セッション失効・EC保存配送先/PSP保存手段解除、ポイント精算は各専用M2Mを使う。旧ID・旧requestIdで再送、メールで対象を検索しない。別DB間の外部参照はUUID/stringでありDB横断FKなし。IdP詳細テーブルには直接SQLを発行しない。

### 5.2.1 共通命名・長さ制約（#141、設計変更案）

5.1は適用済みV2の歴史的な状態であり、変更しない。物理名は複数形snake_case、Domainクラスは単数。既存 `registration_consent` / `identity_link` は追加マイグレーションで `registration_consents` / `identity_links` へ名称変更する。V2を編集せず、既存データとPK・FK・UQ・CHECKを保全する。変更は既存登録・昇格・復元のSQLと同一実装PRで同期し、適用中は旧版アプリを停止する。文字数超過・不適切な既存値を事前検出し、値の切捨てや無断補正はしない。違反があれば移行を停止し対象と件数をPII非露出の形で報告する。

| 項目 | API/Domain/DBの意味的上限 |
|---|---|
| name、kana | 100文字、必須非空白 |
| phone | 32文字、必須非空白 |
| address | 500文字、必須非空白 |
| gender | 32文字、任意。nullまたは空白は既存仕様どおりnullへ正規化 |
| terms_version | 64文字、必須非空白 |
| issuer、subject | 255文字、必須非空白。issuerは検証済みURI（認証境界で判定）、subjectは不透明な識別子。#147 BFF側と整合 |
| case_ref、reason_code、error_code | 既存HTTPの窓口案件参照100・理由コード64、内部エラーコード64。自由記述PIIや外部生応答を保存しない |
| status / channel / requester_type / destination / operation / outcome | 管理された業務コード用の16/32/64文字。各列の意味・許可値はDomainのenumまたは操作コードの契約とCHECKで制約（予約する上限であり自由入力を許さない） |
| actor_ref | サービス内監査用の不透明な主体参照、255文字。issuerとsubjectの単純連結・メール・氏名等は不可。必要なら認証境界で安全な安定識別子を割当てる |
| actor_scope_hash、key_hash、request_digest、issuer_subject_hash | SHA-256系の固定長64桁小文字16進表現を採用、HMACが必要な列は鍵付き。長さ/形式CHECK、照合値と生入力を分離 |

文字数はOpenAPIのmaxLengthとPostgreSQL `VARCHAR(n)` のUnicodeコードポイント基準に合わせる。Javaの `@Size` はStringのUTF-16 code unit数であり、補助文字を含む場合に意味が異なる。既存HTTP契約を狭めないよう、文字数はコードポイント数を検査するJakarta Bean Validationの制約で表現し、NotNull/NotBlank等は標準制約を用いる。null許可項目の正規化と、不変条件（IDとcodeの相違、version非負、仮→本昇格・同一生年月日、状態別プロフィール有無）はDomainで保持する。DBもCHECKで防御するがHTTP境界の検査だけに依存しない。PIIを含む値・ConstraintViolationのinvalidValueをログ/応答に出さない。

Member.Provisional/Full、MemberIdentityLink、Profile、Consentを生成・復元する全経路で、明示的なrecord canonical constructorのフィールド初期化後、キャッシュ済みDomainValidatorで検証（ネスト値に@Valid、必要な制約は@Validと@NotNullを併用）。Springへの依存なし。既存の相関・状態遷移の明示ロジックは残す。境界N-1/N/N+1、補助文字を含む同数文字、必須null/空白、gender未回答、規約版/認証識別子、直接生成/復元・DB既存行移行・ID/code/版/生年月日の不変条件を検査する。依存provider・Harnessの差分を事前確認し、未承認例外なし。

### 5.2.2 会員冪等鍵の継続性証跡（#31承認済み方針のERD差分案・POレビュー対象）

[#31の提案](https://github.com/netakiryosuke/retail-commerce-platform/issues/31#issuecomment-8304495633) と [PO合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/31#issuecomment-8308115632) を具体化する。#473のACTOR/KEY/REQUESTは変更しない。既存 `idempotency_records.hash_key_version` とHMAC列はそのまま使い、記録が0件でも鍵を検証できるよう各会員DBに独立した証跡1行だけを追加する。

```mermaid
erDiagram
  member_idempotency_key_assignments {
    uuid assignment_id PK
    varchar(32) hash_key_version
    varchar(64) continuity_hmac
  }
```

| 追加列 | 制約・意味 |
|---|---|
| assignment_id | DB ownerが初回に割り当てる不透明な一意ID（UUIDを推奨、新規PK既定に沿いUUIDv7）。会員IDやDB名とは別。 |
| hash_key_version | NOT NULL、非空・最大32文字。既存冪等レコードと同じ専用鍵版（秘密値でなく固定の版識別子）。 |
| continuity_hmac | NOT NULL、小文字16進64桁CHECK。会員冪等専用32byte鍵のHMAC-SHA-256。業務のACTOR/KEY/REQUESTと別用途、例：`member-idempotency-key-continuity/v1`、割当IDのcanonical UUID文字列・鍵版を既存の長さ付きUTF-8表現で束縛する（具体vectorは後続実装）。 |

物理配置は会員DBのowner管理schema `key_continuity.member_idempotency_key_assignments` を推奨。業務schemaにCREATE権限を持つ現runtimeとはschema/table所有者を分け、固定のschema修飾名でSELECTだけを許可。INSERT/UPDATE/DELETE/TRUNCATE/DDL・所有者へのSET ROLEは不可。現runtimeのDBレベルCREATE権限も有効化前に分離し、証跡schema欠損時のruntimeによる再作成を拒否する（既存業務schemaの必要権限は維持）。FK・履歴・監査列・別の管理行は不要。1DB/1鍵割当/1行、起動照合では0件・複数件とも拒否する（割当PKだけでは複数行を禁止できないことを明示）。通常のアプリmigration/起動は証跡を作成・上書きしない。

独立したデプロイ側の期待割当ID・版とDBの1行を比較し、実際にACTOR/KEY/REQUESTを計算する鍵でHMACを再計算して照合する。欠損/別鍵/別割当/異版/不明な既存鍵・復元では対象更新を許可しない。既存成功レコードがあるDBへの導入は元鍵・版・DBの独立確認が必要。保証期間中の保存版と現鍵版が不一致なら変更を許可しない。7日保証中に別鍵を作成しない。バックアップの完全cloneは3列とも一致し得るため証跡だけで復元先や時点を証明できない。restore/clone後はownerによる明示的な対応確認まで変更を保留し、独立した期待割当を確認する。新たな外部世代台帳や自動復活機構は設けない。

**今回のPO確認は上図の3列・単一行・owner管理の物理差分のみ。** 鍵版/保管方式の詳細、運用者による初回・復元手順、DDL/ACL、Bean/起動設定、独立した復元検証は後続。Demoの秘密供給は[#74のPO判断](https://github.com/netakiryosuke/retail-commerce-platform/issues/74#issuecomment-8308342686)どおりインフラ整理時に再考する。退会用、BFF用等の鍵への展開、HTTP/UC/既存DB制約変更、実環境操作は本差分の対象外。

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

### 登録・昇格・プロフィール更新の冪等結果（#31、2027-01-01 PO合意）

- 仮/直接本登録は操作 `REGISTER` を共有し、入力型が異なる同じキーは409。昇格 `PROMOTE`、プロフィール/販促同意の変更 `UPDATE`。PATCHは元リクエストの `status: FULL` と必須profileの明示からPROMOTEを判別し、現在状態が変わった再送でも操作名を変えない。通常更新はstatusなし。#31の[追加PO判断](https://github.com/netakiryosuke/retail-commerce-platform/issues/31#issuecomment-8281582918) により、元の部分PATCHの項目差ではなく、正規化後に指定された完成Domainの業務結果を要求同一性の基準とする。異なるPATCHでも同一主体・操作・対象・キー・元expectedVersion・正規化済み業務結果が一致すれば同一再送、別結果は409。Raw JSON、Controllerから渡されたhash、項目presenceは指紋に用いず、既存UC署名を維持する。
- 指紋はASで実際に検証・適用するDomain値から計算する。REGISTERは仮/本種別・規約版・両販促同意・本登録時の全Profile（DOB含む）、PROMOTEは対象会員ID・元expectedVersion・必須Profile（DOB含む）、UPDATEは対象会員ID・元expectedVersion・全編集可能業務属性（本会員のname/kana/phone/address/gender、両販促同意。仮会員は同意のみ、型を区別）。省略で保持された項目も含む。本人主体はSecurityContext由来。既存Domainのgender空白→null、登録の省略販促同意falseを適用し、その他の文字列に暗黙trim/NFC/大小変換なし。固定順の型付き値、nullタグ、UTF-8バイト長＋値、数値・UUID・日付の決定的表現で用途/actor/operationを分離。サーバー生成会員ID（REGISTER）、code、同意時刻、IdPメール、現在版・候補Memberの版（元expectedVersionとは別）、監査値は指紋外。昇格時の初回同意版/時刻・販促同意は変更せず、通常更新時の不変属性もAS/Domainで再照合する。
- Presentationは本文の型・許可フィールド・必須/禁止nullと元If-Matchの形式を検証してから、認可された現在MemberスナップショットへJsonMergePatchを適用し、元スナップショットのID/code/versionを持つ完成Member候補を既存promote/update署名に渡す。候補のversionを元If-Match値で上書きしない。昇格再送時に現在FULLでも候補の生成を可能にし、仮→本という新規操作の可否はASで判定する。仮会員へのprofile変更等の禁止は新規時にAS/Domainで検証する。禁止項目・型違いは再送でも許可しない。PATCHの現在Member取得と書込TXの間の競合に備え、認可・対象・不変属性・版をASが再取得して検証する。[#31 最終PO合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/31#issuecomment-8291252524) により、PATCHプロフィール/販促同意更新は `member.read` AND `member.edit`、昇格は `member.read` AND `member.promote` を要求し、READ不足のPATCHは403とする。GETの `member.read` 認可は変更しない。Controllerは既存 `MemberApplicationService.lookup(UUID memberId)` を再利用して検証済み顧客本人の認可済みスナップショットを取得し、別の候補取得メソッドは追加しない。lookupに冪等キーを渡さず、既存ヘッダー `Idempotency-Key` と元If-Matchを既存 `update` / `promote` に渡す。書込ASはそれぞれ `member.read` と対応する操作権限の両方、検証済み顧客本人、現在値/版・成功記録を従来どおり書込TX内で再確認する。候補取得ではロック/冪等記録照合・書込を行わず、候補をそのままHTTP応答にしない。update/promoteの署名・業務結果/ERDは変更しない。
- 認証/現在資格、主体ロック、対象会員行ロック下で現在認可・退会状態・成功記録を照合する。元expectedVersion・対象・digestが一致する成功記録で現在版＝保存成功版なら成功再送とし、候補の基礎版は元expectedVersionまたは成功版であることを確認する。後の版変更、別入力、残存期限切れは409、退会中/退会済み・認可喪失は403。成功再送に対して元If-Matchと現在版の通常比較や仮→本状態検査を先に行って412/状態競合にしない。記録がない新規操作のみ、現在版=元expectedVersion=候補基礎版を要求して版不一致412、続いて現在状態・不変条件を確認しDomainの操作を行う。異なるキーはこの通常処理とし、結果が同じでも既存成功記録の再送扱いにしない。
- REGISTERも対象の既存登録状態や現在規約版による新規可否の判断より前に認可済み成功再送を判定する。既存ConsentのacceptedAtは非nullだがHTTP入力には含めない。Presentationで既存型を構築する際の時刻もサーバーClock由来とし、ASは渡された時刻を要求値・初回同意確定値として信頼しない。新規成功時にASのClockで採時してConsentに確定、再送では保存した初回時刻を維持する。初回規約版/時刻の生成は同一TXとする。
- 各操作は会員行/認証対応/同意/結果記録を同じDB TXで確定する。V4が扱う状態は `SUCCEEDED`（中間状態や失敗は永続化せずrollback）。`member_id` と `result_ref` は同一会員PK、`result_version` は成功時の楽観ロック用 `Member.version`（非負）。同一主体・操作・キー・対象・元期待版・正規化済み業務結果の再送では再実行せず、現在認可・状態と会員IDを確認する。保存版と現在版が同じなら認可済みDomainから201/200とETag/Locationを再構成（IdPメールは現在確認済み値のみ）。現在版が変化していれば409、最新会員のGETを案内。別業務結果409、退会中/退会済み・認可喪失403。新規操作の If-Match 不一致412とは区別する。
- 固定7日（成功確定時から延長しない）。期限境界 `now >= expires_at` の未削除記録は409、期間を過ぎると再送保証なし。期限切れ行だけ限定運用権限で削除し、常駐ジョブは当初設けない。新規操作は新キー。既存の退会依頼ID・非同期回復/保持契約にこの期限を転用しない。
- 検証例：元版の同一キーでgender:nullと異なる許可項目の同値設定が完成Memberとして同じなら同じ成功結果、別業務結果/元期待版/対象は409。別キーの古い版は412。同一キー昇格後のFULLで同一版再送200、後続更新409、退会/認可喪失403。候補読取後の競合・旧鍵欠損では誤更新/誤成功を返さない。登録の省略販促同意と明示false、gender空白とnullは既存正規化に沿って同値。禁止項目・必須nullの拒否、初回同意時刻保持とPII非出力も試験する。
- 主体・キー・要求の照合値は用途を分離したHMAC-SHA-256、明示的な長さ/区切りを持つ決定的な表現、64桁小文字16進で保存する。環境の秘密から取得する鍵の識別子 `hash_key_version` はVARCHAR(32)非空、キー本体は保管/ログ出力しない。旧再送期間を満了させた後に計画的な鍵ローテーションを行う（無停止の複数世代移行はデモ対象外）、中途の旧鍵喪失時は結果の推測や認可迂回をせず拒否。登録・退会は同一の認証主体DB TXロックを取得し、認可・旧主体拒否記録・会員行/返却結果を照合して確定。既存対応の一意性により同一主体の別キー登録も重複させない。退会側の実装は#33/#34と整合する。
- 初回登録はサーバー設定の現行受理規約版と一致必須（旧版/未入力422）、既存成功キーの同一入力再送は現行利用資格の再認可と保存結果照合を先に行い、更新された規約版だけを理由に登録をやり直さない。仮→本昇格では初回同意の版・時刻と現在の販促同意を維持する。自然な事実として新規規約版の受理と楽観ロック版を区別する。

## 6. 実装粒度・レビュー時の見方

- #31 本人登録・照会・更新・同意/昇格（UC01–06）。登録の原子性/冪等性、Profile不変条件、401/403/409/412、DTO/Domain境界。
- #32 メール変更・通知（UC07/14）、Keycloak正本、メール未確認/旧送信先誤用拒否。
- #33 主体解決/資格/住所、EC側購入受付・退会競合（UC12/13とUC08/11）。EC契約は#16と合わせて検証。
- #34/#35 退会・再登録・回復（UC08/15、#17/#18実サービス連携まで公開しない）。
- #38/#39 管理検索・状態/詳細・代理退会（UC09/10/11）、本人確認案件と認可/監査。
- #30/#37 BFF認証UC16–20、既存の小粒修正は継続可、公開ルート・後続業務契約の実装は本設計PO承認後。 
- 本書とOpenAPIの対応を確認し、設計レビューでエンドポイント過不足・ApplicationService粒度/シグネチャ・ERDの制約/NULL/監査・退会時の外部競合を確認してから実装する。レビュー時の重要な設計変更は元合意との差分をPOに示す。#17ポイント、#18退会後対応、#19イベント最終設計が確定したらリンクを更新する。
