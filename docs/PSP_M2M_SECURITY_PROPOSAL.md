# 模擬PSP M2M認証・商店境界の設計提案（#74）

**PL提案候補・PO未承認。** 既存の [技術構成・認証認可](ARCHITECTURE.md)（#6）、[模擬PSP詳細設計](PSP_API_ERD_USECASES.md)（#119/#144）および [PSP OpenAPI](api/psp.openapi.json) の認証契約を具体化する候補。HTTPパス、JSON、業務不変条件は変更しない。本書は実装指示ではなく、以下の明示合意後に業務ApplicationServiceの認可基盤を実装する。

## 1. 既存契約と未決事項

既存契約はEC backendからのOAuth 2.0 Client Credentialsのみ、署名・発行元・audience・期限・client・操作権限を検証し、ApplicationServiceのMethod Securityと認証済みSecurityContextから商店を取得。顧客/スタッフ/BFFからの直接アクセスなし。明示的なmerchant入力に依存せず、商店IDは非空・最大128コードポイント。PSPの与信・取消・capture・返金・確認token・冪等性の既存契約を維持する。

現時点でPSP向けaudienceの実値、M2M issuer/Realmと許可client、トークン内の機械主体の識別方法、商店紐付け方式、scopeの表現が未確定。以下を決め、実Keycloakの発行tokenと照合してから実装/有効化する。

## 2. 推奨境界（すべて承認候補）

| 項目 | 提案 |
|---|---|
| issuer・署名 | 対象環境の信頼済みKeycloak issuerを正確な値でallowlist。JWKSと許可署名アルゴリズムを設定し、署名・iss・exp・nbf（存在時）を検証。tokenから任意のissuer/JWKS URLを選択しない。顧客/スタッフ発行元を無条件に信頼しない。未設定や検証不能は拒否。 |
| audience | PSP API専用audience（候補名 `psp-api`）。実値はKeycloak client/mapper設計で確定。対象audienceがないtokenを拒否し、顧客・スタッフ・他APIのaudienceやclient IDを代用しない。 |
| EC機械主体 | issuerごとにEC backendの登録済みclient IDとサービスアカウントsubjectをallowlist。Keycloak access tokenの署名済み `azp`（発行対象client候補）と `sub`（サービスアカウント主体候補）を両方照合する案。claim名・値を本書で実運用確定とはせず、実Client Credentialsの発行結果を確認する。登録clientとsubjectの組が一致しない、片方しかない、型が不正なら拒否。ユーザーtoken・ID token・Auth.js JWTを受け入れない。 |
| grant境界 | EC用clientをClient Credentials（サービスアカウント）専用とし、他grant・ユーザー代理/トークン交換を許さない構成を提案。access tokenとしての識別条件を実Keycloakで確認し、`azp`だけ、名前の接頭辞、role、未検証grant claimだけで機械認証を成立させない。署名・issuer・audience・主体照合を別々に満たすこと。 |
| merchant | 検証済み (issuer, client ID, service-account subject) → 単一merchant IDのサーバー側allowlistを推奨。値は既存の非空/最大128コードポイント制約を満たす。未登録・曖昧なマッピングを拒否し、外部リクエストのmerchant ID、ヘッダー、JWTの任意merchant claimは商店選択に使用しない。他商店の値を主張しても照会/操作権限を得られない。必要な複数商店の運用は別設計。 |
| 操作scope | 署名済みaccess tokenの正規scope（提案：OAuthの空白区切り `scope` claim）から完全一致で許可。未設定・型不正・対象scope欠落は拒否。realm/client role、ワイルドカード、接頭辞一致、他scopeへの暗黙昇格を認めない。scope表現・mapperの実値は実Keycloakで確認。 |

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

## 4. 実装前の決定と検証

- PO/PLでPSP audience実値、対象環境のissuer/Realm、EC client/サービスアカウント主体の登録・検証claim、Client Credentials専用設定とscope mapper、サーバー側merchantマッピング・管理方針を確定する。本書には実環境設定・実秘密・実Card情報を含めない。
- 実Keycloak Client Credentialsの正常tokenを使う正例、署名不正・issuer/audience/期限不正・missing/malformed claim、許可外client/subject、別grant・顧客/スタッフ/ID token、scope欠落・他scope・roleだけ・wildcard、merchant未登録・曖昧・外部merchant偽装、無認証SecurityContextを拒否する負例。対象操作前に認可され、他商店の検索・lookup・再送・token確認・更新が成立しないことを検証する。拒否時DB更新・token消費なし、raw tokenや秘密のログ非露出、401/403/404の共通エラーも確認。
- POMの依存追加が必要なら最小構成を別差分で検証し、Harness実測の例外はPO承認後に限定対応。承認前の例外・設定変更・HTTP公開は行わない。実装/CI/Keycloak/DB試験は本設計候補では未実施。
