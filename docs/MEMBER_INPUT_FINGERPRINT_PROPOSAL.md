# 会員登録・変更の入力指紋を結び付ける設計判断案（#31 / #299）

**PL（Dot）｜未承認の提案。実装・正本設計の変更はPO確認後。** 根拠：[#31 PO判断](https://github.com/netakiryosuke/retail-commerce-platform/issues/31#issuecomment-8279825517)、[#299 設計確定](https://github.com/netakiryosuke/retail-commerce-platform/pull/299)、[会員詳細設計 §3・冪等結果](https://github.com/netakiryosuke/retail-commerce-platform/blob/677d4b006fcba96b0ae01d1329fbf06521718f94/docs/MEMBER_API_ERD_USECASES.md)、[登録](https://github.com/netakiryosuke/retail-commerce-platform/blob/677d4b006fcba96b0ae01d1329fbf06521718f94/docs/api/member/register-member.md)・[更新](https://github.com/netakiryosuke/retail-commerce-platform/blob/677d4b006fcba96b0ae01d1329fbf06521718f94/docs/api/member/update-member.md)・[OpenAPI](https://github.com/netakiryosuke/retail-commerce-platform/blob/677d4b006fcba96b0ae01d1329fbf06521718f94/docs/api/member.openapi.json)、AGENTS.md。承認済みの7日保持・認可・同版再送・HMAC・TX・HTTP schema/statusは変更しない。

## 1. 両立しない理由と推奨

現行署名 UC01/02 は MemberRegistrationApplicationService.register(Consent[, Profile], IdempotencyKey)、UC03 は同 promote(Member.Full, long, IdempotencyKey)、UC05/06 は MemberApplicationService.update(Member, long, IdempotencyKey)。現設計ではControllerが現在Memberに元部分PATCHを適用する。しかし更新前の性別がnull・newsletterがfalseの場合、「profile.gender: null」だけと「consent.newsletter: false」だけは同じ完成Memberになる。省略と明示false/nullの区別も復元不能。別入力を409とする#299とは両立しない。昇格の再送も現在Fullから操作判別・仮会員候補構築を行うと、正当な再送まで失敗する。現在のDomain ConsentはacceptedAt必須だが登録bodyには存在せず、Controllerによる仮時刻生成も指紋の意味を混ぜる。

推奨：DTOではなく業務上の変更意思を表す不変Domain VOで元の意図を保持し、Domain自身が現在Memberへの適用と不変条件を担当する。HTTP/JSON/JWT/鍵はDomainへ持ち込まない。ASは引き続き承認済みUCを直接オーケストレーションする。以下は**署名変更候補**であり、承認済みのままとは扱わない。

| UC・既存クラス | 推奨署名（戻り値不変） |
| --- | --- |
| 01/02 MemberRegistrationApplicationService | Member.Provisional register(RegistrationConsent consent, IdempotencyKey idempotencyKey) / Member.Full register(RegistrationConsent consent, Profile profile, IdempotencyKey idempotencyKey) |
| 03 同上 | Member.Full promote(UUID memberId, PromotionProfile profile, long expectedVersion, IdempotencyKey idempotencyKey) |
| 05/06 MemberApplicationService | Member update(UUID memberId, MemberChanges changes, long expectedVersion, IdempotencyKey idempotencyKey) |

RegistrationConsentは規約版と販促同意の業務値のみ。新規登録時、ASの既存Clockから初回同意時刻を決定してConsentを生成（仮時刻なし）。PromotionProfileは必須Profileを再利用し、genderを明示したかの情報のみ保持（未指定ならProfile.genderはnull、明示nullは別意思）。MemberChangesは許可項目 name/kana/phone/address/gender/newsletter/directMail の変更意思だけを持つ一つのVO。型付き未指定・設定・消去を表し、消去可能はgenderのみ、falseは設定。変更項目なし・必須項目null・禁止項目を拒否。初回同意版/時刻・DOB・ID/code・状態・versionは変更意思に含めず、Domainが現在値を保持する。VOの生成時制約と適用時の状態制約を分離し、不変条件にBean Validation等を再利用する。退会UC・Repository/ASの戻り値・表示用Domain原則は不変。

代案：現署名に元意思のVOを追加し完成Memberと両方を渡すことは可能だが、同一TXで意図から再構築し両者一致を検証する二重表現になり、再送で不要な現在Member生成も残る。IdempotencyKeyにpayload/hash/JSONを付加すると、キーという不透明な識別子に秘匿・操作・業務入力を混ぜ、退会等へも波及し、別のDomain入力との不一致を防げない。Controllerの計算済みhash、ThreadLocal・生JSONのAS引渡しも不可。推奨は最小の型変更とし、別Lookup/UseCase/技術ServiceへUCを移さない。

## 2. 正規化された意思の指紋（v1候補）

Controllerは既存oneOf・許可フィールドを厳密検査し、重複キー・余分な項目・型違い・必須nullを拒否、元bodyから仮/本・昇格/通常更新を決定する。状態を見て操作を再分類しない。元の部分PATCHを完成Memberに変換してから指紋を取らない。AS内で検証されたVOそのものから指紋を作り、同じVOをDomainの状態変更に利用する。登録は明示既定falseと省略、任意genderの省略とnullを等価とする正規化案。PATCH（昇格含む）は省略と明示nullを区別、現行Profileのgender空白→null正規化に従い、明示空白と明示nullは同じ消去意思として扱う案。その他文字列に暗黙trim・NFC・大小文字変換なし。JSONの順序・空白・エスケープ表記に依存しない。上記等価性の境界もPO確認する。

- 既存環境秘密と鍵版から、用途ラベルの異なるHMAC-SHA-256を計算。actor_scope_hashは検証済みissuer+subject、key_hashは検証済み主体・operation・不透明key、request_digestは主体照合値・operation・登録種別・対象memberId（REGISTERは対象なし）・元expectedVersion（REGISTERはなし）・型付き意思の固定順フィールドを明示的に結合。文字列は正常UnicodeのUTF-8バイト長＋値、数値は固定幅正規整数、UUIDは固定16バイト、日付はISO日付、booleanは固定タグ、未指定/明示null/値は異なるタグ。用途・format v1・鍵版も明示して境界を曖昧にしない。実装前にバイト列の厳密仕様と固定テストベクトルを確定する。下位の暗号実装は秘密管理を担うPort/Infrastructureに閉じ、ASで正規化済み意味入力と照合を結び付ける。
- DBは承認済みの各64桁小文字16進HMAC・hash_key_version・結果ID/版・期限などのみ。生キー/主体/PII、JSON、計算前のバイト列を永続化・ログ出力しない。生成ID・code・同意時刻・メール/トークン/現在Member値は要求指紋に含めない。旧鍵期間終了後の計画的交替、旧鍵喪失時は推測や登録し直しで代替しない。仕様変更も旧7日再送期間と整合する移行が必要。

## 3. AS内の再送判定順序と確認テスト

Method Securityで操作ごとの権限を検査し、現在の検証済み本人・IdP資格をASで取得。同一主体ロック（登録・退会と共通）と対象会員行ロックの既存設計に従い、現在所有者・退会/旧主体拒否・資格を確認して指紋/成功記録を照合。認可喪失403・別入力/期限切れ残存/成功版変更409。成功記録同一かつ現在版一致なら**元If-Matchが現在版より古くても再実行せず**成功結果（認可済みDomain/現在確認済みメール）を返す。記録なしの新規操作だけ現在expectedVersionを検証（412）、現行規約版・状態を確認しDomain生成/適用、Member/IdentityLink/ConsentとSUCCEEDED結果（同版・7日保持）を同一TXで保存し、失敗はrollback。現在状態から操作を変えない。本人対象確認の既存404/403契約も維持する。

試験例：登録の仮/本同キー409、明示falseと省略の同値、順序違い同値、別名/別版/別主体/別対象で区別、Unicode忠実性、PATCH省略対明示null/false、異なる項目だが完成Member同値でも409、昇格後の同一成功版再送200、後続編集409、認可喪失403、新規版不一致412、同時同キー1回変更と同時別入力競合、鍵版不整合/期限切れ/rollback、PII非出力。変更前のHTTP schema/status、戻りDomain、同意保持、認可/TXテストも維持する。POが署名と正規化の等価性を承認するまで関連UCの署名変更・公開実装をしない。
