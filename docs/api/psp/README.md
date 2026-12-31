# 模擬PSP API定義書

#119 詳細設計候補。[OpenAPI](../psp.openapi.json) ／ [ERD・UC・詳細設計](../../PSP_API_ERD_USECASES.md)

| API | Method | Endpoint |
|---|---|---|
| [PSP顧客参照検索](search-payment-customers.md) | GET | `/payment-customers` |
| [PSP顧客登録](create-payment-customer.md) | POST | `/payment-customers` |
| [PSP顧客照会](lookup-payment-customer.md) | GET | `/payment-customers/{customerId}` |
| [支払手段検索](search-payment-methods.md) | GET | `/payment-customers/{customerId}/payment-methods` |
| [模擬支払手段登録](create-payment-method.md) | POST | `/payment-customers/{customerId}/payment-methods` |
| [支払手段照会](lookup-payment-method.md) | GET | `/payment-customers/{customerId}/payment-methods/{methodId}` |
| [支払手段無効化](deactivate-payment-method.md) | DELETE | `/payment-customers/{customerId}/payment-methods/{methodId}` |
| [模擬カード確認発行](create-payment-method-verification.md) | POST | `/payment-method-verifications` |
| [模擬カード確認状態照会](lookup-payment-method-verification.md) | GET | `/payment-method-verifications/{verificationId}` |
| [オーソリ結果検索](search-authorizations.md) | GET | `/authorizations` |
| [オーソリ要求](create-authorization.md) | POST | `/authorizations` |
| [オーソリ結果照会](lookup-authorization.md) | GET | `/authorizations/{authorizationId}` |
| [オーソリ取消](create-authorization-void.md) | POST | `/authorizations/{authorizationId}/void` |
| [取消結果照会](lookup-authorization-void.md) | GET | `/authorizations/{authorizationId}/void` |
| [売上確定結果検索](search-captures.md) | GET | `/captures` |
| [売上確定](create-capture.md) | POST | `/captures` |
| [売上確定結果照会](lookup-capture.md) | GET | `/captures/{captureId}` |
| [返金結果検索](search-refunds.md) | GET | `/refunds` |
| [全一部返金](create-refund.md) | POST | `/refunds` |
| [返金結果照会](lookup-refund.md) | GET | `/refunds/{refundId}` |

共通型、文字列長、Unicode、Domain/DB制約は[詳細設計 §4.1](../../PSP_API_ERD_USECASES.md) を参照。支払手段一覧の要素も同じPaymentMethod制約を適用する。HTTPパス・JSONフィールド・業務契約は変更しない。

エラー応答は [共通Problem Details契約](../PROBLEM_DETAILS.md)（`application/problem+json`、401時の `WWW-Authenticate`）に従う。
