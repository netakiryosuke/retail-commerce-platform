# #31 会員冪等指紋の固定バイト・鍵連続性案（PO未承認）

**設計判断用候補。実装指示ではない。** #299/#327 で承認された業務結果の同一性、[会員詳細設計](MEMBER_API_ERD_USECASES.md)・V4 idempotency_records を具体化する案。#329 のPSP専用鍵・UTF-8長/BE UUID/整数・固定vector・独立した継続性確認と同じ考え方を採るが、会員基盤の鍵/namespace/フィールドは分離する。HTTP/JsonMergePatch/UC署名/認可/既存ERD/DDL・実装は変更しない。PATCH候補取得の認可とconsent/marketingConsent名称差は別途判断。

## 1. format v1（固定候補）

ASは認証済みissuer/subjectと、既存UCが受け取る実際に検証済みのDomain入力から計算を要求する。Infrastructureが信頼済み鍵でHMAC-SHA-256を計算し、32byte結果の小文字16進64文字を保存する。会員冪等専用の暗号学的乱数32byte鍵を用い、PSP/認証/退会主体保護等の別用途の鍵と共有しない。以下のタグ・順序・定数を永続互換契約として承認後固定し、将来変更時にv1記録を無断で再解釈しない。鍵版は暗号鍵の識別子でありformat版とは別。

`||` はbyte列の連結（区切り挿入なし）。異なる型は以下のタグで明示し、文字列はUnicode scalar列のUTF-8（BOMなし）、既存長さ・不正サロゲート/NUL制約を先に適用。標準の置換fallbackを使わない。以下の6値以外のタグを定義しない。

| タグ | 記号 | 値の固定表現 |
|---|---|---|
| 00 | N | null専用、後続bytesなし（本契約ではgenderのみ） |
| 01 | T(s) | UTF-8 byte数の4byte unsigned big-endian、その後にUTF-8 bytes。空文字も別の値 |
| 02 | U(id) | UUIDの標準16byte、上位64bit→下位64bit、それぞれbig-endian（wire canonical UUIDは既存契約） |
| 03 | V(n) | 元expectedVersionをJava longの非負整数として8byte big-endian。浮動小数やETag文字列そのものは使わない |
| 04 | D(d) | LocalDate.toString()のISO-8601（既存Domainの年/月/日。時刻・zoneなし）、4byte unsigned big-endian byte数＋UTF-8 |
| 05 | B(b) | 1byte、false=00、true=01 |

T/U/V/D/Bの表現は台帳型の範囲内。新しい値制約やtrim/NFC/大小文字変換を追加しない。元If-Matchは既存の構文を検証して数値化した元期待版をVで表現し、候補Member.version/成功versionは使用しない。例：N=00、T("")=0100000000、T("A")=010000000141、T("あ")=0100000003e38182、V(7)=030000000000000007、B(false)=0500、B(true)=0501。

```text
prefix(label) = T("retail-commerce/member/idempotency/v1") || T(label)
                || T(issuer) || T(subject)
actor_scope_hash = lowerHex(HMAC(secret, prefix("ACTOR")))
key_hash = lowerHex(HMAC(secret, prefix("KEY") || T(operation) || T(originalIdempotencyKey)))
request_digest = lowerHex(HMAC(secret, prefix("REQUEST") || T(operation) || fields))
```

ACTORは操作横断で同一、KEY/REQUESTは操作・主体に分離。operationは既存IdempotencyRecordKey.OperationのASCII固定REGISTER/PROMOTE/UPDATE。入力キーをrequest_digestに重複追加しない（PKのkey_hashで照合）。hash_key_versionは鍵の選択/保存に用い、フレームには入れない。Key/Actor/Requestは他用途のHMACと同一入力扱いにしない。

現行Domain Profileは name/kana/birthDate/phone/address/gender。name/kana/addressはそれぞれ既存Domainの単一文字列（HTTP表示の分割名や郵便番号などの推測・入れ替え・新規構造化なし）。今後構造化する設計変更ではnested field順・互換性を別途決める。以下は現在の全フィールド/組順の固定。genderは既存Profileで空白→nullに正規化した後、null=N、それ以外=T(gender)。登録で省略されたnewsletter/directMailは既存false。その他は既存Domainの検証済み値をそのまま使う。

```text
profile = T(name) || T(kana) || D(birthDate) || T(phone) || T(address) || gender
editableProfile = T(name) || T(kana) || T(phone) || T(address) || gender
consents = B(newsletter) || B(directMail)
```

| 操作・型 | fields（固定順） |
|---|---|
| REGISTER / PROVISIONAL | T("PROVISIONAL") \|\| T(termsVersion) \|\| consents |
| REGISTER / FULL | T("FULL") \|\| T(termsVersion) \|\| consents \|\| profile |
| PROMOTE | U(targetMemberId) \|\| V(originalExpectedVersion) \|\| profile |
| UPDATE / PROVISIONAL | T("PROVISIONAL") \|\| U(targetMemberId) \|\| V(originalExpectedVersion) \|\| consents |
| UPDATE / FULL | T("FULL") \|\| U(targetMemberId) \|\| V(originalExpectedVersion) \|\| editableProfile \|\| consents |

request_digestは生JSONの空白/項目presence/順に依存しない。UPDATEでは省略項目を含め完成Domainの全編集可能属性を含める。REGISTERのサーバー生成ID、会員code、初回acceptedAt、IdPメール、候補Memberの基礎版/現在版/成功版、監査は除外する。PROMOTEでは登録時同意（初回版・時刻・現在販促同意）を変えないため指紋に再度入れず、既存値との整合はAS/Domainで確認。UPDATEでDOB/初回規約版/同意時刻は指紋外だが改変許可ではなく、不変条件を別に照合。認証済み現在資格・対象認可・状態・TXロックは既存合意を維持する。

## 2. 固定synthetic vector

実秘密・実PIIを用いない。key bytes hex=000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f、issuer=https://fixture.invalid/realm、subject=fixture-subject、原キー=fixture-key-123456、targetMemberId=018f0000-0000-7000-8000-000000000001、元expectedVersion=7、termsVersion=v1、newsletter=true、directMail=false。Profile(name="合成", kana="ごうせい", birthDate=2000-02-29, phone="0000000000", address="試験住所", gender=null)。以下は入力bytesそのものとHMAC-SHA256 hexを固定した候補。PSP #329 のVOID既知vectorとRFC4231 case1で計算器を照合済み（実装/CI実行ではない）。

| 用途・操作 | byte数 | HMAC hex |
|---|---:|---|
| ACTOR | 106 | `9e3e58057da90d712c8bf8c35ce06b6167d760b68673ad59a5485f59ad76e704` |
| KEY/REGISTER | 140 | `fe28f72337ba3ea8ad05b2404c014c8de30d2c3385713647dcc4282c69d3b6c9` |
| KEY/PROMOTE | 139 | `17f26c02998c5f194b7e8daa7fc542f408849b6735d1f04cbc237b58f0aca35f` |
| KEY/UPDATE | 138 | `7c5d1a51c8e4864aeda2514435eef2730cea1b7d5d406bc48e3ad34933ec113a` |
| REQUEST/REGISTER/PROVISIONAL | 148 | `37b1443c8163d681a4a3707ddbb7f2a3b6356f1ec55623839b14ce651980aa50` |
| REQUEST/REGISTER/FULL | 217 | `aae6414f8142cb97af2f8c3ae0b0dabcaaad1e2c57281ba2c4cb88b8c1efb2d9` |
| REQUEST/PROMOTE | 222 | `f2eabbab4886aa8fff89a0d660ab3be51862adbe3ddfd6b516d3a2236ca1a9da` |
| REQUEST/UPDATE/PROVISIONAL | 165 | `604d18482eef8dd84b3ecbc4aad82aed49113119fc59a6833016cd2509da0719` |
| REQUEST/UPDATE/FULL | 219 | `8facb3e0e5f7aba8e658c613e8c832ebb807ca8edc72a0a92ecca58dad1fde12` |

```text
ACTOR
010000002572657461696c2d636f6d6d657263652f6d656d6265722f6964656d706f74656e63792f763101000000054143544f52010000001d68747470733a2f2f666978747572652e696e76616c69642f7265616c6d010000000f666978747572652d7375626a656374
KEY/REGISTER
010000002572657461696c2d636f6d6d657263652f6d656d6265722f6964656d706f74656e63792f763101000000034b4559010000001d68747470733a2f2f666978747572652e696e76616c69642f7265616c6d010000000f666978747572652d7375626a656374010000000852454749535445520100000012666978747572652d6b65792d313233343536
KEY/PROMOTE
010000002572657461696c2d636f6d6d657263652f6d656d6265722f6964656d706f74656e63792f763101000000034b4559010000001d68747470733a2f2f666978747572652e696e76616c69642f7265616c6d010000000f666978747572652d7375626a656374010000000750524f4d4f54450100000012666978747572652d6b65792d313233343536
KEY/UPDATE
010000002572657461696c2d636f6d6d657263652f6d656d6265722f6964656d706f74656e63792f763101000000034b4559010000001d68747470733a2f2f666978747572652e696e76616c69642f7265616c6d010000000f666978747572652d7375626a65637401000000065550444154450100000012666978747572652d6b65792d313233343536
REQUEST/REGISTER/PROVISIONAL
010000002572657461696c2d636f6d6d657263652f6d656d6265722f6964656d706f74656e63792f7631010000000752455155455354010000001d68747470733a2f2f666978747572652e696e76616c69642f7265616c6d010000000f666978747572652d7375626a65637401000000085245474953544552010000000b50524f564953494f4e414c0100000002763105010500
REQUEST/REGISTER/FULL
010000002572657461696c2d636f6d6d657263652f6d656d6265722f6964656d706f74656e63792f7631010000000752455155455354010000001d68747470733a2f2f666978747572652e696e76616c69642f7265616c6d010000000f666978747572652d7375626a65637401000000085245474953544552010000000446554c4c01000000027631050105000100000006e59088e68890010000000ce38194e38186e3819be38184040000000a323030302d30322d3239010000000a30303030303030303030010000000ce8a9a6e9a893e4bd8fe6898000
REQUEST/PROMOTE
010000002572657461696c2d636f6d6d657263652f6d656d6265722f6964656d706f74656e63792f7631010000000752455155455354010000001d68747470733a2f2f666978747572652e696e76616c69642f7265616c6d010000000f666978747572652d7375626a656374010000000750524f4d4f544502018f00000000700080000000000000010300000000000000070100000006e59088e68890010000000ce38194e38186e3819be38184040000000a323030302d30322d3239010000000a30303030303030303030010000000ce8a9a6e9a893e4bd8fe6898000
REQUEST/UPDATE/PROVISIONAL
010000002572657461696c2d636f6d6d657263652f6d656d6265722f6964656d706f74656e63792f7631010000000752455155455354010000001d68747470733a2f2f666978747572652e696e76616c69642f7265616c6d010000000f666978747572652d7375626a6563740100000006555044415445010000000b50524f564953494f4e414c02018f000000007000800000000000000103000000000000000705010500
REQUEST/UPDATE/FULL
010000002572657461696c2d636f6d6d657263652f6d656d6265722f6964656d706f74656e63792f7631010000000752455155455354010000001d68747470733a2f2f666978747572652e696e76616c69642f7265616c6d010000000f666978747572652d7375626a6563740100000006555044415445010000000446554c4c02018f00000000700080000000000000010300000000000000070100000006e59088e68890010000000ce38194e38186e3819be38184010000000a30303030303030303030010000000ce8a9a6e9a893e4bd8fe689800005010500
```

実装時はtyped framingとHMACを独立再計算しgolden vector全9を比較。UUID/分割文字列、Unicode補助文字/結合文字、N vs T(""), raw大文字/空白、gender空白→null、登録省略販促同意false、異なる主体/操作/対象/元期待版/業務結果の不一致、除外されたサーバー生成値の一致、元PATCHが異なっても完成値同じ場合の一致を検証する。秘密、入力bytes、生キー、PII、計算済みhashのログ/例外/HTTP出力は禁止。固定vectorは合成テストのみ、通常環境で使用しない。

## 3. 鍵連続性・旧鍵喪失（追加DDLなしの候補）

**問題：** V4のPKは(actor_scope_hash,operation,key_hash)。hash_key_versionは非空VARCHAR(32)、ただし独立のDB鍵世代sentinelはない。別鍵で現在のHMACを作って検索すると旧記録が見えず、取得後にrecord.hashKeyVersionを比較しても遅い。事前確認なしの新規登録・更新は二重実行になる。

- 専用鍵は秘密管理の immutable version に紐付け、信頼済み環境から同一DB利用の全インスタンスに同一鍵を供給。別の秘密値に同一versionを割り当てない。hash_key_versionの既存長さ制約を維持し、provider版識別子が32文字を超える場合の一意な管理上の対応を承認してから利用。alias/currentポインタのみを真正な証跡として扱わない。
- デプロイ管理にDBの識別/環境割当・immutable鍵版・初回稼働/変更時の独立照合と承認記録を秘密本体を含めず保全する。鍵欠損、32byte不一致、同一DBインスタンス間の設定・証跡不一致、誤割当、旧鍵喪失、証跡が検証不能、版再利用疑義は変更操作をfail closed（候補503、秘密を含まない運用エラー）とする。正しい長さの別鍵はV4の版文字列だけでは検出できない。同じversionで鍵が置換された事態はproviderの不変版/割当証跡によって防ぎ、V4 sentinelなしにはDBだけから暗号学的に証明できない。この証拠を確保できない環境では実装を有効化しない。DB空だけを初期導入/再初期化の根拠としない。
- 単一世代運用のデモ案は、全REGISTER/PROMOTE/UPDATE書込TXと期限清掃が同じDB namespace lockを取得し、保持中に版連続性を検査する。追加DDL不要の具体案は `LOCK TABLE public.idempotency_records IN SHARE ROW EXCLUSIVE MODE`（PostgreSQL、自己競合/INSERT競合）を既存主体/会員行ロックより先に同じ書込みTXで取る。全書込・清掃は順序を統一し、ロック待機後に現在の記録を観測できるTX snapshotを使う（既存TX境界は変更しない、実装時実DB検証）。ロック下で信頼済み現在鍵版と全残存行のhash_key_versionを照合し、旧版の未期限記録かつ利用不能なら検索前にfail closed。旧版の期限切れ未削除行も、どの入力に対応するか現在鍵で探索不能（既存409契約）のため、保守的に全変更を止め、承認済み期限清掃だけを待つ。見えない記録を未登録として扱わない。現在鍵版のみ/記録なしでも運用証跡が不明なら拒否。続いて既存の主体ロック/対象会員行ロック/認可・成功再送照合を行い、成功記録の追加までnamespace lockを保持。通常GETはこの変更用lockを必要としない。
- 単一世代切替は全インスタンス/ワーカー停止・書込drain、旧版の全再送保証期間満了と削除完了の証跡を確認した後、独立承認された新しいimmutable版を全インスタンスに同時配備してから再開する。固定7日（成功時から延長しない）を守り、清掃は既存の限定運用権限だけが同一namespace lock内、検証済みサーバー時刻で `expires_at <= now` の行のみ削除する。未期限行を鍵紛失への回避策で削除しない。常駐jobは追加しない。書込側の旧鍵喪失時の一律拒否と、限定清掃の期限判定を分離。鍵がある通常の同一キー期限切れ残存行は既存409、その後の保証なしを維持。新鍵で旧行を更新・推測・再HMACしない。
- 運用上の全変更直列化はデモ規模の保守的候補であり、性能・権限・lock競合を実DBで検証する。全書込対象がlockを通ることが実装前提。既存V4には鍵世代sentinelがないため、外部運用証跡なしに版再利用/鍵置換を自動検出する完全な方法は**ない**。並行mixed version、無停止回転、複数世代検索、追加DDL/永続sentinelは別のPO判断。旧鍵の復旧・運用照合が不能な状態では安全な再送を保証できない旨を記録して止める。

## 4. 判断・検証

PO確認が必要なのは (1) v1 literal namespace/tag registry/固定field順/32byte専用鍵、(2) V4のみの事前連続性guard・全書込lock・限定清掃/切替手順・運用証跡、(3) 証跡不明のfail closed（503候補）。実装前に、旧版未期限/期限切れ残存/清掃境界/鍵喪失・同名版誤割当/複数worker競合/ロールバック/既存主体ロックとの順序/不正入力を、専有PGと合成fixtureで検証する。#31のPATCH候補取得認可、schema名称差、登録/更新フロー有効化、実環境鍵設定は本案の対象外。
