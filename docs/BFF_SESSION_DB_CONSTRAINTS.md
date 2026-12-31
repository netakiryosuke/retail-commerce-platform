# BFF認証セッションDB 物理名・入力/保存制約の設計候補（#147）

[Issue #147](https://github.com/netakiryosuke/retail-commerce-platform/issues/147) ／ [#30](https://github.com/netakiryosuke/retail-commerce-platform/issues/30) ／ [会員詳細設計（現行ERD・認証節）](MEMBER_API_ERD_USECASES.md) ／ [会員ライフサイクル §7](MEMBER_LIFECYCLE.md) ／ [#141](https://github.com/netakiryosuke/retail-commerce-platform/issues/141) ／ [共通方針](../AGENTS.md)

本書は現行main `be6b8e016b6fae322fd9c17e91788a0e08aaf0cd` の顧客BFFを根拠に、物理名と有界文字列の後続候補だけを提案する。#141設計PR [#151](https://github.com/netakiryosuke/retail-commerce-platform/pull/151) は未マージであり、本書は会員設計文書の現行ERDを上書きしない。#141のPOレビュー後に相互参照・制約の整合を確認する。#30の公開ルート・E2Eや既存migrationは変更しない。本書の未確定候補をそのまま実装しない。

## 1. 現行の正本・保存状態

- [001](../apps/storefront/db/migrations/001_auth_sessions.sql) / [002](../apps/storefront/db/migrations/002_auth_logout_events.sql) / [003](../apps/storefront/db/migrations/003_auth_session_gate.sql) / [004](../apps/storefront/db/migrations/004_authentication_boundary.sql)
- [SessionStore](../apps/storefront/src/lib/auth/session/session-store.ts) / [TokenVault](../apps/storefront/src/lib/auth/session/token-vault.ts) / [KeycloakTokens](../apps/storefront/src/lib/auth/keycloak/keycloak-tokens.ts) / [BCL入口](../apps/storefront/src/lib/auth/keycloak/backchannel-logout.ts) / [KeycloakRefresh](../apps/storefront/src/lib/auth/keycloak/keycloak-refresh.ts) / [DBゲート](../apps/storefront/src/lib/auth/postgres-session-database.ts)
- [PR #65（マージ済）](https://github.com/netakiryosuke/retail-commerce-platform/pull/65)・[PR #138（マージ済）](https://github.com/netakiryosuke/retail-commerce-platform/pull/138)・[運用手順](../apps/storefront/README.md)。

| 現行物理表 | 現行文字列列・制約 |
|---|---|
| auth_sessions | reference_hash TEXT PK 長さ64、issuer/subject/key_id/encrypted_tokens TEXT NOT NULL、identity_session TEXT nullable |
| auth_logout_events | issuer TEXT NOT NULL、jti_hash/event_hash TEXT NOT NULL 長さ64、identity_session/subject TEXT nullable（いずれか必須）、PK(issuer,jti_hash) |
| auth_session_gate | 文字列列なし。singleton BOOLEAN PK（TRUEのみ）、accepting BOOLEAN、epoch BIGINT >0、server_started_at TIMESTAMPTZ、authenticated_after BIGINT >=0（004） |

001のgeneration INTEGER >=0（暗号AADにも使用）、session_epoch BIGINT >=0（003）、各期限TIMESTAMPTZ、refresh_claim UUIDとrefresh_deadline TIMESTAMPTZのNULL対、revoked_at TIMESTAMPTZ、idle<=absoluteの制約、002のissued_at BIGINT（Unix秒）・expires_at TIMESTAMPTZは維持する。ゲートepochはPG bigint文字列表現からJS BigIntで扱い、Numberへ狭めない。発行/認証時刻の既存単位・DB時刻判定を変更しない。

## 2. 後続物理ERD候補

auth_sessions/auth_logout_eventsは既に複数形。singleton行であっても物理表名は `auth_session_gates` とする。singleton制約と単一行は維持し、複数ゲートや認証DBの統合を意味しない。以下はPO確認・後述の実装前検証を条件とする候補である。文字列のうち新規上限が未確認のものを直ちに狭めないこと。

~~~mermaid
erDiagram
  auth_sessions {
    varchar(64) reference_hash PK
    varchar(255) issuer
    varchar(255) subject
    varchar(1024) identity_session
    varchar(128) key_id
    text encrypted_tokens
    integer generation
    bigint session_epoch
    timestamptz access_expires_at
    timestamptz absolute_expires_at
    timestamptz idle_expires_at
    uuid refresh_claim
    timestamptz refresh_deadline
    timestamptz revoked_at
  }
  auth_logout_events {
    varchar(255) issuer PK
    varchar(64) jti_hash PK
    varchar(64) event_hash
    varchar(1024) identity_session
    varchar(1024) subject
    bigint issued_at
    timestamptz expires_at
  }
  auth_session_gates {
    boolean singleton PK
    boolean accepting
    bigint epoch
    timestamptz server_started_at
    bigint authenticated_after
  }
~~~

表間FKは追加しない。失効イベントは該当セッションが未作成/削除後でも保持する。gateとsession_epochも参照制約ではなく既存SQL・トランザクションで一致を検査する。NULLの範囲、複合PK、全CHECK/索引、保持期間は現行と同じ。hash列の形式、文字列の上限を追加する場合は次項の条件を満たす。

## 3. ID・鍵版・hashの上限と検証境界

| 値 | 現行のコード・契約 | 後続候補／条件 |
|---|---|---|
| issuer | customerIssuerがURLの完全一致、HTTPS（localhost/127.0.0.1のみHTTP例外）、固定realmパス、資格情報等なしを確認。署名検証は固定issuerと比較。長さ上限なし。会員OpenAPIのissuerはURI maxLength 255 | 両表VARCHAR(255)。設定起動時に同じ上限を確認し、実IdPと#141の既存契約を満たした場合のみ採用。現行値を正規化で別識別子にしない |
| セッションsubject | verifyLoginで非空文字列・access/ID両token一致。長さ制約なし。refreshは保存主体と完全一致。会員APIはsubject 1〜255 | auth_sessions.subject VARCHAR(255)＋非空CHECK（会員APIの現行契約に合致）。ただし既存BFF初回loginは255超を拒否していないため互換性変更候補。#141とPO合意・実IdP/既存値確認後、create/verifyLogin/復元を揃える |
| sid (identity_session) | verifyLoginは非空・両token一致、長さ制約なし。refreshで同じsidを確認。BCLは1〜1024 JS UTF-16コードユニット | 両表VARCHAR(1024)＋非NULL時非空CHECK候補。現行auth_sessions.identity_sessionのNULL許容を保持（新規loginでは必須）。login側を同じBCL照合範囲に合わせる案は現行の長いsidを拒否し得るためPO・実IdP確認必須 |
| BCL sub/jti | verifyLogoutのvalidIdentity: 1〜1024 UTF-16コードユニット。sid/sub少なくとも一つ必須。両方ある場合の一致確認を維持。jti生値は保存しない | auth_logout_events.subject VARCHAR(1024)＋非NULL時非空を候補。会員APIの255と安易に同じにせず、従来受理した有効な署名済みBCLを失わない。jtiは既存1〜1024の入力検証後SHA-256へ。BCL側の現行上限は狭めない |
| reference_hash / jti_hash / event_hash | referenceは32ランダムbyte→base64url 43字（正規表現確認）、referenceHash/jti_hash/event_hashはNode SHA-256 lowercase hex 64字。DDLは長さ64のみ | VARCHAR(64)＋正確なASCII小文字16進64字CHECK。過去のhashを再計算・書換えない。session reference・jti原文はDBには残さない |
| key_id | TokenVaultでactiveKeyId非空・Mapに存在を確認、実鍵は32 byte。テストの例はv1/v2、全キーIDの長さ/文字種上限なし | VARCHAR(128)＋非空CHECK候補。128は鍵管理用の提案値であり、現行の約束でも実鍵長でもない。実行時のactive/全旧鍵版を検証し、設定・ローテーションで許容長を確定した後のみ採用。鍵版文字列はAADに入るのでtrim/正規化/再命名禁止 |

会員側の現行OpenAPI [GET /member-identities](api/member.openapi.json) の issuer/subject maxLength 255 が根拠であり、#151がまだPO未承認でも同上限は既存APIの文書契約である。ただしOIDCのsub/sidは不透明な文字列、BFF側でUUIDやメールアドレスに固定しない。ハッシュ・鍵版・実鍵・OAuthトークンを相互に置換しない。主体文字列は大文字小文字を区別し、完全一致を維持する。

OpenAPIのmaxLengthとPG UTF-8 VARCHAR(n)はUnicodeコードポイント単位。JavaScript String.lengthはUTF-16コードユニット、Buffer.byteLengthはUTF-8バイト。会員側255の制約はコードポイントとして明示し、既存BCL1024はUTF-16単位のまま（例：補助文字512個で1024単位）。PG VARCHAR(1024)単体はUTF-16 1024を完全には担保しないため、TS実行時チェックを維持する（必要なら同じ意味のDB CHECKを検証して追加）。NULや不正サロゲートを暗黙変換で別主体にしない。DBが表現できない値は成功として扱わず、安全な拒否・エラー分類を実装レビューで確認する（現行BCLはDB永続化障害503）。コードポイント数、UTF-16数、バイト数の境界を別々に試験する。失効通知で非ASCIIなどが従来受理されたことを前提に、勝手な文字種制限を追加しない。

**索引のバイト上限（未検証・移行前ゲート）**：現行auth_sessions(issuer,subject)/(issuer,identity_session) と auth_logout_events(issuer,identity_session)/(issuer,subject,issued_at) は文字列の実バイト数が大きいとB-tree索引の行サイズ制限に抵触し得る。1024 UTF-16単位はBMPの3byte文字で3072byteになり得る。VARCHARへの変更だけで解消しない。現行PG17.12の索引・page sizeで非圧縮可能な境界値を実測し、既存有効なBCLを保存できない場合は実装を止め、別途索引設計（ハッシュ候補索引＋必ず元文字列完全一致、衝突時も誤失効なし、既存認可・検索結果不変）をPOレビューする。単にBCLの上限を255へ下げて退避しない。

## 4. 暗号文は業務文字列ではなくバイト制約

TokenVaultは `JSON.stringify(Tokens)` のUTF-8バイトをAES-256-GCMで暗号化し、12byte nonce + 16byte tag + 暗号文をpaddingなしbase64url文字列で保持。AADは既存の ["storefront-auth-v1", reference_hash, generation, key_id]。暗号形式/鍵/世代を変更しない。

- verifyLogin/verifyRefreshはトークン有無・署名・対象・時刻・主体/スコープ等を検証するが、生access/refresh/ID token長の明示上限なし。KeycloakRefreshはfetchの5秒timeoutとJSON形検証のみで、応答本文の最大バイト数は指定していない。Auth.jsのID/アクセストークン入力もこのリポジトリでは最大サイズ未確定。TokenVault.decryptは最小29byteと復号後の文字列型・access/refresh非空を確認するが上限なし。鍵版上限も未確定。
- BCLフォーム `MAX_FORM_BYTES=16384` は署名済みlogout_tokenの受信フォームだけであり、login/refresh応答や保存token bundleの上限ではない。現行のフォーム型/重複/大きさ・JWT必須claim/有効期間・400/503/200は維持する。
- `encrypted_tokens` は現行TEXTを維持し、byte上限の採用後に `octet_length(encrypted_tokens)` CHECKとbase64url形式（既存のエンコーダ出力）を明示する候補。VARCHAR(255)等の業務文字列長にはしない。BYTEAへの形式変換や再暗号化も本件スコープ外。
- 実上限を決めるには、採用Keycloakの実token長（許可realm/client、email、role/scope/audience、鍵ローテーション）、Auth.js token endpointの受信可能サイズ、既存プロキシ設定、最大refresh応答、各BFFのメモリ/DB制約をテストIDで確認し、値自体ではなく最大バイト数のみ記録する。実運用の数字はmainからは確認できない。
- **PO判断前の計算例（未承認）**：UTF-8 JSON token bundle上限64 KiBを候補とした場合、暗号バイトは65,536+28=65,564byte、パディングなしbase64url最大 `ceil(4*(65,536+28)/3)=87,419` ASCII byte。JSONのキー・区切り・エスケープを含む実 `Buffer.byteLength(JSON.stringify(tokens), "utf8")` の総量を基準にする。個別token上限やHTTP response上限はこれと別途妥当な値を決定し、巨大応答を処理前に制限できるか検証する。現行の実最大を証明した数値ではないためCHECK/入力拒否を直ちに追加しない。

採用時はlogin/refreshの入口とVaultのencrypt/decrypt・DB復元時で一貫したTS実行時検証を行う。TSの型宣言だけでは実行時の安全性がない。署名検証と型・長さ検証の順序を考慮し、未信頼サイズはdecode/JSON解析前にも安全な上限を設ける。異常時は値や鍵をログに出さず、loginは失敗、refreshで新tokenを保存できなければセッションを再認証対象として閉じ、旧refreshを再送しない。BCLは永続化していない200を返さない。既存失効通知の有効なサイズ範囲を削減しない。Java Bean Validationの依存をTypeScriptに持ち込まない。

## 5. 既存データ・運用を保持する追加migration案（実装別PR）

1. #30の現在の公開ルート/E2Eと変更順序をPM/PLで調整し、PO承認済みの上限のみ対象にする。実稼働キー/トークンの値や個人データを出さず、最大長・上限超件数・形式不一致件数、PK/索引制約、NULL、鍵版の有効性を確認。復号試験は復号可能であるべき未失効・有効セッション（移行前、外部入口遮断中）および旧鍵版のテストfixtureに限定する。現行revoke/revokeIdentity/recoverは失効時にgenerationだけを増やして暗号文を変更しないため、失効済み行は現generationのAADで復号できないのが正常である。失効済み行は復号の復活・再暗号化を求めず、暗号文のbyte同一性と旧参照拒否を確認する。上限超が1件でもあれば移行を停止、容量/契約を再設計する。無条件truncate、substring、再ハッシュ、暗号文再暗号化、行消去で合わせない。
2. 001〜004は変更せず、一意な次番号の追加migrationを用意する。旧BFFの混在は不可。外部入口を閉じ、専用DB所有者で現行close.sqlの排他ロック `pg_advisory_xact_lock(48130,1)` と同じキーを使用し、受付を閉じたまま既存値検証、auth_session_gate→auth_session_gatesのRENAME（データ保持）、承認済みVARCHAR/CHECKの追加をトランザクションで実施する。ゲートのsingleton行とepoch/authenticated_afterを初期化しない。文字列への明示キャストでPGが超過値を切り捨てる可能性を避け、長さ検証後に型変更し、件数/内容・hash/暗号文/索引/制約を照合する。失敗時rollbackし旧受付を勝手に開かない。
3. [init-local.sql](../apps/storefront/db/init-local.sql)、[close.sql](../apps/storefront/db/operations/close.sql)、[recover.sql](../apps/storefront/db/operations/recover.sql)、SessionStoreの全ゲート参照、PostgresSessionDatabaseのゲートSELECT、README・unit/real-PG testのSQLを同一実装変更で同期。新規DBへのmigration順と既存DB 004→次版を両方確認する。DBは専用論理DB、PUBLICから接続/スキーマ権限撤去。現行の非所有 `storefront_auth_app` はauth_sessions SELECT/INSERT/UPDATE、auth_logout_events SELECT/INSERT、gate SELECTのみ。RENAME後も権限・所有者維持をACLで確認する（現行に明示RLSはなし）。顧客/従業員も別DB/ロール/鍵/設定/クッキー、Keycloakや会員DBと共有しない。
4. 旧BFF/IdP進行中の認可終了、旧state/PKCE Cookie無効化、時計差5秒以内を確認して、既存recover.sqlの意味（全旧session失効、generation増加・refresh_claim取消、epoch増加、起動時刻と単調なauthenticated_after更新、受付再開を同一TX）を維持した新表名の運用で復旧する。[現行READMEの復旧手順](../apps/storefront/README.md)に従い、障害前のepochを未観測だったBFFは管理復旧後に再起動する。旧Cookie・旧auth_timeの遅延create・遅延refresh拒否と、復旧下限を厳密に超える新auth_timeの再認証（同じ秒も拒否）による新ログイン成功を各BFFで確認後に外部入口を開く。BCLを記録できない間は成功扱いしない。失効データ・鍵・暗号文は承認済み保持方針のまま。復旧により既存旧セッションが失効することは既存契約であり、移行時に利用者が再認証を要する点を事前に運用合意する。

## 6. POレビュー・実装の受入条件

- 物理名・hashの厳密制約は提案可。255 issuer/初回subject、1024 sid、128鍵版、暗号文/HTTP応答上限は上記の契約・測定・PO承認なしに有効化しない。特にBCLの1024 UTF-16と16,384byteフォーム、既存会員255 codepointを混同しない。未検証な索引上限の解消方式と失効通知到達性を別途確認する。
- 現行の試験（SessionStore/TokenVault、KeycloakTokens/Refresh、BCL、実PG 17.12）に加え、255/256コードポイント、1023/1024/1025 UTF-16単位、補助文字/結合文字、UTF-8 byte境界、hash64/63/65・非16進、鍵版・暗号文形式/サイズ境界、既存長い行を切捨てないmigration失敗、鍵ローテーション/復号可能であるべき未失効・有効セッションと旧鍵fixtureでの旧暗号文復号を検証する。移行前から失効済みの行、およびrecoverで失効した行は復号成功を要求せず、暗号文のbyte同一性・旧参照拒否を検証する。ログには入力値でなく安全な分類・件数のみ。
- 実PGで新規/既存migration、全ACLと索引、BCL sidのみ/subのみ/両者/欠落/相違/再送、並行refresh（1回のみ）、logoutと遅延create/refresh、DB障害・再起動・復旧epoch（障害前未観測BFFの管理復旧後再起動を含む）・auth_time境界（下限超の新認証のみ受理）、旧Cookie拒否を確認する。実Keycloak・HTTPS公開routeでメール確認/ログイン、BCL失効・通信障害、tokenサイズ境界を検証する。#30の既存受入を減らさない。
- 本書はソース・契約の点検と暗号長の計算であり、実DB/Keycloak/HTTPS/既存データ量/実鍵版・索引限界は未計測。後続の実装と通常の独立/公式レビュー、CI、PO明示レビューを必要とする。
