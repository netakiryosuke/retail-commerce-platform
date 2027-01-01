# 模擬PSP M2M認証・商店境界の設計（#74 / #284）

[#284 の PO 合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/284#issuecomment-8278101535) を反映した設計。既存の [M2M共通認証契約](ARCHITECTURE.md#m2m-共通認証契約284)、[模擬PSP詳細設計](PSP_API_ERD_USECASES.md)（#119/#144）および [PSP OpenAPI](api/psp.openapi.json) の認証契約を具体化する。HTTPパス、JSON、業務不変条件は変更しない。設計PRのレビュー・承認後に認可基盤を実装・実環境検証する。

## 1. 既存契約と確定事項

既存契約はEC backendからのOAuth 2.0 Client Credentialsのみ、署名・発行元・audience・期限・client・操作権限を検証し、ApplicationServiceのMethod Securityと認証済みSecurityContextから商店を取得。顧客/スタッフ/BFFからの直接アクセスなし。明示的なmerchant入力に依存せず、商店IDは非空・最大128コードポイント。PSPの与信・取消・capture・返金・確認token・冪等性の既存契約を維持する。

PSPのRealm、client、audience、主体検証、商店紐付け、scope、失効方針は以下のとおり確定した。環境固有の値・mapper 設定は実Keycloakの発行tokenと照合してから有効化する。

## 2. 確定した境界

| 項目 | 契約 |
|---|---|
| issuer・署名 | 対象環境の信頼済みKeycloak `m2m` Realm issuerを正確な値でallowlist。JWKSとRS256を設定し、署名・iss・exp・nbf（存在時）を検証。tokenから任意のissuer/JWKS URLを選択しない。顧客/スタッフ発行元を拒否する。未設定や検証不能は拒否。 |
| audience | PSP API専用の単一audience `psp-api`。対象audienceがない、または他audienceを含むtokenを拒否し、顧客・スタッフ・他APIのaudienceやclient IDを代用しない。 |
| EC機械主体 | issuerごとにEC backendの登録済みclient ID `ec-psp` とサービスアカウントsubjectをallowlist。Keycloak access tokenの署名済み `azp`（client ID）と `sub`（サービスアカウント主体）の登録組を照合する。実Client Credentialsの発行結果を確認し、実subは環境設定で管理する。登録clientとsubjectの組が一致しない、片方しかない、型が不正なら拒否。ユーザーtoken・ID token・Auth.js JWTを受け入れない。 |
| grant境界 | EC用confidential clientをClient Credentials（サービスアカウント）専用とし、他grant・ユーザー代理/トークン交換を許さない。access tokenとしての識別条件を実Keycloakで確認し、`azp`だけ、名前の接頭辞、role、未検証grant claimだけで機械認証を成立させない。署名・issuer・audience・主体照合を別々に満たすこと。 |
| merchant | 検証済み (issuer, client ID, service-account subject) → 単一merchant IDのサーバー側allowlistで決定する。値は既存の非空/最大128コードポイント制約を満たす。未登録・曖昧なマッピングを拒否し、外部リクエストのmerchant ID、ヘッダー、JWTの任意merchant claimは商店選択に使用しない。他商店の値を主張しても照会/操作権限を得られない。必要な複数商店の運用は別設計。 |
| 操作scope | 署名済みaccess tokenの空白区切り `scope` claimから完全一致で許可。未設定・型不正・対象scope欠落・用途外scopeは拒否。realm/client role、ワイルドカード、接頭辞一致、他scopeへの暗黙昇格を認めない。scope表現・mapperの実値は実Keycloakで確認。 |
| 失効方針 | access token の寿命は最大5分。毎要求のintrospectionは行わない。通常のclient停止・権限剥奪は最大TTLまでの既発行token有効性を許容し、緊急時は対象主体の受信API allowlist登録を失効させる。 |

有効な認証情報からのみSecurityContextのPSP用認証主体を構成し、ApplicationServiceはMethod Securityで操作scopeをチェック、そこから解決したmerchantを既存のmerchant-scoped Repositoryに渡す。Controllerにmerchant指定を追加せず、DomainにJWT/Spring依存を入れない。構成・認証結果・例外・ログに生token/秘密・機微な拒否値を出さない。認証できないtokenは401、認証済みでも操作/商店の許可がなければ403、他商店のリソース存在を秘匿する場合は既存404契約に従う（[共通Problem Details](api/PROBLEM_DETAILS.md)）。

## 3. 既存scope（変更しない）

| UC | 対象scope |
|---|---|
| 01 | psp.customer.write |
| 02/03 | psp.customer.read |
| 04/07 | psp.method.write |
| 05/06 | psp.method.read |
| 19/20 | psp.method.verify |
| 08 | psp.authorize |
| 09/10/12 | psp.authorization.read |
| 11 | psp.void |
| 13 | psp.capture |
| 14/15 | psp.capture.read |
| 16 | psp.refund |
| 17/18 | psp.refund.read |

## 4. 実装時の設定と検証

- 確定済みの Realm/client/audience/claim/scope と単一merchant境界に沿って、対象環境のissuer・実sub・secret・merchantマッピング、Client Credentials専用設定とscope mapperを構成し、実際の発行tokenで検証する。本書には実環境の値・実秘密・実Card情報を含めない。
- 実Keycloak Client Credentialsの正常tokenを使う正例、署名不正・issuer/audience（混合も含む）/期限不正・missing/malformed claim、許可外client/subject、別grant・顧客/スタッフ/ID token、scope欠落・他scope・roleだけ・wildcard、鍵rotation、client停止/権限剥奪後の最大TTL経過と緊急allowlist失効（既発行tokenも拒否）、merchant未登録・曖昧・外部merchant偽装、無認証SecurityContextを拒否する負例。対象操作前に認可され、他商店の検索・lookup・再送・token確認・更新が成立しないことを検証する。拒否時DB更新・token消費なし、raw tokenや秘密のログ非露出、401/403/404の共通エラーも確認。
- POMの依存追加が必要なら最小構成を別差分で検証し、Harness実測の例外はPO承認後に限定対応。承認前の例外・設定変更・HTTP公開は行わない。実装/CI/Keycloak/DB試験は本設計差分では未実施。
