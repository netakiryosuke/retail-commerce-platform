# 会員基盤 API定義書

#115 のレビュー反映候補。RESTリソース中心、顧客・従業員・M2MでURLを分割しない。各API操作に個別定義書を作成。機械可読仕様は [OpenAPI 3.1](../member.openapi.json)、業務／ERD／UCは [会員詳細設計](../../MEMBER_API_ERD_USECASES.md)。

| API | Method | Endpoint |
| --- | --- | --- |
| [会員登録](register-member.md) | POST | `/members` |
| [会員一覧取得](list-members.md) | GET | `/members` |
| [会員詳細・状態取得](get-member.md) | GET | `/members/{memberId}` |
| [会員情報更新・本会員昇格](update-member.md) | PATCH | `/members/{memberId}` |
| [退会依頼作成](create-withdrawal-request.md) | POST | `/members/{memberId}/withdrawal-requests` |
| [退会依頼取得](get-withdrawal-request.md) | GET | `/members/{memberId}/withdrawal-requests/{requestId}` |
| [退会依頼確定](update-withdrawal-request.md) | PATCH | `/members/{memberId}/withdrawal-requests/{requestId}` |
| [会員認証関連の取得](list-member-identities.md) | GET | `/member-identities` |
| [会員資格取得](get-eligibility.md) | GET | `/members/{memberId}/eligibility` |
| [会員登録住所取得](get-registered-address.md) | GET | `/members/{memberId}/registered-address` |
| [会員通知宛先取得](resolve-notification-destination.md) | GET | `/members/{memberId}/notification-destination` |
