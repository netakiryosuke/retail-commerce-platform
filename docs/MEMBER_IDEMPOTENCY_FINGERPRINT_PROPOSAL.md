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

### 3.1 推奨：単一鍵世代の外部連続性証跡と会員単位の並行性

- 専用鍵は秘密管理の不変versionに紐付け、認可された同一DB利用の全writerが、信頼済みの単一active key generation・immutable secret version・DB/環境割当を同じ正本に対して確認する。別の秘密値に同じversionを割り当てない。hash_key_versionの既存長さ制約を維持し、provider版識別子が32文字を超える場合の一意な管理上の対応は承認してから利用。alias/currentポインタ・writer自身の自己申告を真正な証跡として扱わない。
- デプロイ管理にDB識別・環境/immutable鍵版・writer世代割当・初回稼働/変更時の独立照合・承認・旧writer停止/再開禁止の証跡を、秘密本体を含めず保全。単なる起動時自己検査では不十分で、再起動/復帰を含むwriterの実際の変更権限が現在の世代割当に結び付くことを、変更を受け付ける前に確認できることが有効化の前提。現在世代を管理する信頼できる正本と、旧writerを排除する具体手段（配備/起動制御・書込資格の失効等）の採用可否は別途確認する。古い設定/キャッシュに基づくwriterの自動復帰を許さない。通常は会員単位の既存主体/会員行ロックで並行処理し、全会員共通の排他lockや全台帳走査を各requestに課さない。
- 新規有効化、writer世代変更、起動/復帰時の継続性確認では、後述のnamespace排他境界内でDB残存行のhash_key_versionを照合し、正本が示すactive版と一致しない旧版が残っていれば変更を受け付けない。未期限で鍵利用不能なら検索前にfail closed。期限切れの未削除旧版も、その入力を現在鍵で探索不能（既存409契約）のため、保守的に限定清掃まで変更を止める。現在鍵版のみ/記録なしでも外部証跡が不明なら拒否。通常の同一鍵の記録取得では保存hash_key_versionも確認し、不一致は正常結果にしない。見えない記録を未登録とみなす前に、外部連続性の確認が有効であることを確認する。
- 鍵欠損、32byte不一致、同一DBのwriter間設定/証跡不一致、誤割当、旧鍵喪失、証跡が検証不能、版再利用疑義は変更操作をfail closed（503候補、秘密を含まない運用エラー）。正長の別鍵を同versionで使う事態はV4の版文字列/残存行の検査だけでは検出不能。immutable版証跡と秘密管理の割当によって防げることを検証し、それが保証不能なら変更機能を有効化しない。DB空だけを初期導入/再初期化の根拠としない。

### 3.2 namespace lockの比較・推奨範囲

| 方式 | 並行性と保証 |
|---|---|
| 各変更TXの `LOCK TABLE public.idempotency_records IN SHARE ROW EXCLUSIVE MODE` | writer全体を直列化するため、独立会員の書込みも競合する。ToC規模には推奨しない。空台帳に最初の行を作る際の版混在を検出しやすいが、同名版の別秘密や旧writer復帰の正当性は保証できない |
| 単一active世代証跡＋必要時shared advisory lock（推奨候補） | 正本の世代割当が全writerで固定され、通常会員間の並行性を維持する。rotation/限定清掃/世代検査だけ同一namespaceのexclusive lockを使い、書込みと排他する。shared lock単独は鍵版混在の防止策ではない |
| DB永続世代sentinel等 | 空台帳時も世代のDB内照合を可能にする追加設計案。V4には存在せず、DDL/鍵確認情報/運用を勝手に追加しない |

Shared方式を採用する場合の具体候補：予約された同一DB namespace ID（割当/衝突検証は実装前に決定）に対する `pg_advisory_xact_lock_shared(namespace_id)` を通常変更TXで主体/会員行lockより先に取得し、既存認可・成功再送・保存まで保持する。世代検査/切替/清掃のTXは同じIDの `pg_advisory_xact_lock(namespace_id)` を用いる。全writerと限定清掃でlock順を統一し、待機後の現在DB状態を確認できるTX snapshotを使う。通常GETは変更用lockを必要としない。lock取得と同じTXで外部active世代証跡を検証し、検証不能な場合は処理しない。通常時に全writerの単一世代固定・旧writer排除を独立に保証できれば、台帳全行の世代確認は有効化/復帰/切替のexclusive境界で実施でき、通常の書込は既存会員単位の排他を維持できる。

**残る限界：** shared lockの下では空台帳を同時に読んだ異なる鍵版のwriterが共に「既存なし」と判断して挿入できる。V4には空台帳でも唯一の世代を示すsentinelがなく、旧writerが後日復帰することもDBのshared lockだけでは排除できない。同versionの別秘密は非空台帳でも版照合では検出できない。従って、no-mixed-deployment / active世代の変更権限 / 旧writerの排除 / immutable secret version割当が信頼できる外部制御で保証されていることが必要。証跡と制御の実効性を確認できない場合はfail closedを選び、全表exclusiveでの通常運用を安易に採用せず、DB sentinelを含む別PO設計判断に戻す。

### 3.3 限定清掃・単一世代切替

- 全インスタンス/ワーカーの新規受付を停止し、書込をdrain、旧writer復帰を禁止した状態でexclusive namespace境界内から旧版の全再送保証期間満了・削除完了を確認する。新旧混在のrolling deploymentをしない。独立承認した新immutable版・DB割当を正本に固定、全writerの割当を確認した後に変更受付を再開する。
- 固定7日（成功時から延長しない）を守る。清掃は既存の限定運用権限だけが同じexclusive namespace lock内で、検証済みサーバー時刻に対して `expires_at <= now` の行のみ削除する。未期限行を鍵紛失への回避策で削除しない。常駐jobは追加しない。書込側の旧鍵喪失時の一律拒否と限定清掃の期限判定を分離。鍵が利用できる通常の同一キー期限切れ残存行は既存409、その後の保証なしを維持。新鍵で旧行を更新・推測・再HMACしない。
- 無停止回転、複数世代検索、追加DDL/永続sentinelは別PO判断。運用証跡なしにV4のみで完全な鍵連続性を保証できるとは主張しない。

## 4. 判断・検証

PO確認が必要なのは (1) v1 literal namespace/tag registry/固定field順/32byte専用鍵、(2) 信頼できる外部active鍵世代証跡/no mixed deployment制御、shared namespace lockの必要性・割当/権限と限定清掃/切替手順、追加DDLなしで安全性が保証不能な場合の別判断、(3) 証跡不明のfail closed（503候補）。実装前に、独立会員の書込並行性、shared-vs-exclusive排他、空台帳のmixed-generation競合、旧writer復帰/設定誤り、未期限/期限切れ旧版・清掃境界・鍵喪失/同名版誤割当、ロールバック/既存主体ロックとの順序/不正入力を、専有PGと合成fixtureで検証する。#31のPATCH候補取得認可、schema名称差、登録/更新フロー有効化、実環境鍵設定は本案の対象外。
