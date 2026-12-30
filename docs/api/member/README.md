# 会員基盤 API定義書

#115 POレビュー反映候補。[OpenAPI 3.1](../member.openapi.json) ／ [詳細設計](../../MEMBER_API_ERD_USECASES.md)

| API | Method | Endpoint |
| --- | --- | --- |
| [会員登録](register-member.md) | POST | `/members` |
| [会員一覧取得](list-members.md) | GET | `/members` |
| [会員詳細・状態取得](get-member.md) | GET | `/members/{memberId}` |
| [会員情報更新・本会員昇格](update-member.md) | PATCH | `/members/{memberId}` |
| [会員退会（論理削除）](withdraw-member.md) | DELETE | `/members/{memberId}` |
| [退会処理状態取得](get-withdrawal-request.md) | GET | `/members/{memberId}/withdrawal-requests/{requestId}` |
| [会員認証関連の取得](list-member-identities.md) | GET | `/member-identities` |
| [会員資格取得](get-eligibility.md) | GET | `/members/{memberId}/eligibility` |
| [会員通知宛先取得](resolve-notification-destination.md) | GET | `/members/{memberId}/notification-destination` |
