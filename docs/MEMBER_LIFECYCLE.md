# 会員ライフサイクルと認証・認可の詳細設計案

[Issue #14](https://github.com/netakiryosuke/retail-commerce-platform/issues/14) の [PO・PL 合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/14#issuecomment-8170883180)を、[業務フロー](BUSINESS_FLOW.md)と[構成書](ARCHITECTURE.md)に沿って具体化する。仮登録を経ない直接本登録も認める。[会員サービス](../services/member/README.md)は現在ヘルス確認まで、[顧客 Web](../apps/storefront/README.md) はモックまで。以下の API、保存形式、本人確認手段、整合性制御は実装前の提案である。

## 1. 業務合意と不変条件

```mermaid
stateDiagram-v2
  [*] --> Anonymous
  state "未登録・匿名" as Anonymous
  state "認証のみ・会員なし" as Identity
  Anonymous --> Identity: Keycloak 登録・認証
  Identity --> PROVISIONAL: メール確認・規約同意
  Identity --> FULL: 確認・同意と必須プロフィール
  PROVISIONAL --> FULL: 必須プロフィールを補完
  PROVISIONAL --> WITHDRAWN: 本人または代理退会成立
  FULL --> WITHDRAWN: 本人または代理退会成立
  WITHDRAWN --> [*]
```

最初の2状態は会員行を持たない。ログアウトは会員状態を変えない。店舗 QR も同じ仮登録画面に誘導し、メール確認と登録完了後に会員コードを表示する。POS 連携は対象外。

| 主体 | 本人に許可する操作 | 購入・ポイント |
| --- | --- | --- |
| 匿名・メール未確認 | 閲覧、カート、認証・メール確認 | すべて不可 |
| 確認済みで未登録 | 上記に加え、自分の仮登録または直接本登録 | すべて不可 |
| PROVISIONAL | 自分の照会・同意変更・昇格・退会 | 購入・獲得可、利用不可 |
| FULL | 自分の照会・プロフィールと同意の更新・退会 | 購入・獲得・利用可。残高等の判定はポイント側 |
| WITHDRAWN | 旧会員としての操作不可。匿名の公開機能は利用可 | 新規購入・獲得・利用不可。既存取引の精算は別経路 |
| スタッフ | 専用権限の範囲で検索、詳細・状態照会、代理退会。任意の代理編集は禁止 | 顧客へのなりすまし不可 |
| サービス主体 | 呼出元別に必要な照会・後処理のみ | 機械の資格だけでは購入・ポイント利用不可 |

- 仮・本とも確認済みメールと規約同意が必須。規約の版・同意日時を記録する。メルマガと DM はそれぞれ任意・初期値オフで、同意・撤回を個別記録する。住所のない場合は郵送しない。
- 本登録・昇格には氏名、カナ、生年月日、電話番号、本人の登録住所が必須。性別は任意で未回答・削除を許す。更新後も必須値を空にできない。生年月日の訂正手続きは要確認。仮登録時にこれらを要求しない。
- 内部の memberId（UUID）と利用者向け一意会員コードは別物。昇格で両方、履歴、ポイントを引き継ぐ。降格・退会取消は認めない。コードやメールを知っていても認可しない。
- 本人住所は存在すれば配送先候補に常に含める。仮会員は住所未登録でも EC で配送先を入力できる。別配送先リストと選択時の配送先スナップショットは EC 所有。本人住所の更新で過去注文を書き換えない。
- 保存済み決済手段は模擬 PSP、PSP 顧客との対応は EC が所有。選択時に取得し、オーソリは注文確定時。会員・EC は PAN・CVC を保存しない。決済 Port は EC の Application 層に置く。

## 2. 集約と永続化の提案

Member 集約が状態遷移・必須値・同意・資格の規則を守る。Application Service が本人・権限・対象を検証し、外部照会とトランザクションを調整する。認証主体の解決、会員保存、IdP、EC との連携は Application の Port と Infrastructure の実装に分ける。Member に subject・JWT・Spring 型を渡さない。同じモデルと DB で照会・更新し、CQRS は導入しない。

| 保存境界 | 制約と扱い |
| --- | --- |
| 会員 DB の member | memberId 主キー、ランダム生成した会員コードに UNIQUE、状態・版番号、プロフィールと同意。コード衝突時だけ生成し直す。退会時は会員コードを失効し参照・再払い出しを防ぐための照合値だけ残す案 |
| 認証対応表 | (issuer, subject) 主キー、memberId は UNIQUE・外部キー。発行元は顧客 Realm 固定、subject は検証済みトークンから取得。同一顧客が各 API で同じ sub になる設定を試験する。メール変更で再紐付けしない |
| 処理記録 | 登録主体または会員・操作・冪等キーに一意制約。正規化入力の鍵付きダイジェストと結果参照を記録し、PII 入り応答を保存しない。処理中の退会は会員ごとに1件。後処理は依頼 ID・宛先ごとに一意 |
| Keycloak | ID、パスワード・再設定、確認済みメール、確認待ちメール、MFA、SSO セッションを所有。顧客の同一メール重複は禁止。プロフィールの二重登録を避ける |

**登録の順序** — 顧客が Keycloak で登録・本人認証を済ませる。BFF から受けた顧客トークンを検証し、会員 API が IdP の現在の有効状態とメール確認を照合する。会員 DB の1トランザクションで仮または本の会員行、認証対応、同意、冪等結果を確定する。IdP を後から作る経路や DB だけでの登録 API は設けない。

- IdP のみ成功した場合は次回ログインで登録を再開する。DB 失敗時に IdP アカウントを重複作成しない。同じキー・同一入力の再送は現在の認可を再確認して同じ結果を返す。異なる入力でのキー再利用は 409。
- 並行する仮・本登録は認証対応の一意制約で片方だけ確定する。敗者は全体をロールバック後、再送なら結果を再読込し、それ以外は 409。仮登録が先なら明示的に昇格する。昇格・更新・退会開始は版と状態を条件に更新し、更新件数0なら再読込を要求する。
- IdP と DB の間に分散トランザクションはない。照合直後の IdP 削除も想定し、ログイン・保護操作時の再照合と定期突合で孤立行を検出する。対応欠損・主体無効は利用を止め監査付きで調査し、メール一致で自動復旧しない。照合不能時は 503 とし、未登録と区別する。

## 3. API と権限の候補

パスは会員 API 配下。C は顧客 Realm、S はスタッフ Realm、M は機械用の許可済み issuer と client credentials 専用クライアント。M の Realm 配置は未決定。各行の audience と権限の両方を要求する。

| 主体 / audience | メソッド・パス | 必要な権限と制約 |
| --- | --- | --- |
| C / member-api | POST `/me/registrations` | member.register。種別 PROVISIONAL / FULL と同意・必要項目だけを受け、201 と会員コード・状態を返す |
| C / member-api | POST `/me/promotion` | member.promote。仮会員のみ。住所を含む必須項目と版を検証 |
| C / member-api | GET・PATCH `/me` | member.read / member.edit。本人のみ。PATCH は状態別の編集可能項目だけ。ID・状態・メール・権限の直接指定は禁止 |
| C / member-api | POST `/me/withdrawals` | member.withdraw。直近の再認証必須。未完了取引を検査 |
| S / member-admin-api | POST `/admin/members/search`、GET `/admin/members/{ref}/status`、GET `/admin/members/{ref}` | search / status / detail を分離。会員コード完全一致、最小のマスク済み一覧、詳細は別認可。ref は検索結果の内部参照。件数制限・照会監査 |
| S / member-admin-api | POST `/admin/members/{ref}/withdrawals` | delegated-withdraw。MFA 再確認、本人確認済み依頼の証跡 ID と理由必須。同じ退会処理を呼ぶ |
| M / member-internal | POST `/internal/eligibility` | EC・ポイントに個別の read 権限。信頼済み memberId と目的を検証し、必要な可否・版だけ返す。住所・メールは含めない |
| M / member-internal | POST `/internal/registered-address` | EC の checkout.address のみ。本人に紐づく checkout に限定し、本人住所候補または未登録だけを返す |

EC は自 API 向け顧客トークンを検証してから、自身の機械資格で会員の主体解決 Port を呼ぶ案（EC 専用 resolve、検証済み issuer・sub → memberId のみ）。利用者入力で主体を上書きできないようにする。機械資格は本人の証明にならないため、EC 側で注文所有者を照合し、ポイントには認可済み注文の ID と対象だけを渡す。第三者の ID 差替え・別サービスからの resolve を拒否する。

**応答契約** — 読取・更新成功は 200。更新に If-Match、登録・昇格・退会に Idempotency-Key を要求する。401 は認証失敗・不正 issuer/audience・期限切れ、403 は権限不足・確認不足・退会済み、404 は本人未登録または開示不可の対象、409 は状態競合・未完了取引、412 は版不一致、422 は入力・同意不備、429 は過剰試行、503 は依存障害。エラーは安定したコード・相関 ID と安全な項目名だけに絞り、存在推測・トークン・PII の露出を防ぐ。
