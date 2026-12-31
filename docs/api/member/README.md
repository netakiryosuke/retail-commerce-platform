# 会員基盤 API定義書

#115 POレビュー反映候補。[OpenAPI 3.1](../member.openapi.json) ／ [詳細設計](../../MEMBER_API_ERD_USECASES.md)

正本IDの `uuid` は[共通契約 #155](../../ORDER_EVENT_ID_CONTRACT.md)の小文字・ハイフン付き36字。既存外部ID・業務キー・相関ID・コードはそれぞれの既存文字列契約を維持する。`memberCode` は既存の表示用業務コード（既存 `format:uuid` のまま）として正本 `memberId` と区別する。退会の `Idempotency-Key` は正本 `requestId` を兼ねるため同じ標準36字UUID制約を適用する。

| API | Method | Endpoint |
| --- | --- | --- |
| [会員登録](register-member.md) | POST | `/members` |
| [会員一覧取得](list-members.md) | GET | `/members` |
| [会員詳細・状態取得](get-member.md) | GET | `/members/{memberId}` |
| [会員情報更新・本会員昇格](update-member.md) | PATCH | `/members/{memberId}` |
| [会員退会（論理削除）](withdraw-member.md) | DELETE | `/members/{memberId}` |
| [退会処理状態取得](get-withdrawal-request.md) | GET | `/members/{memberId}/withdrawal-requests/{requestId}` |
| [会員認証関連の取得](list-member-identities.md) | GET | `/member-identities` |
| [会員資格取得](get-eligibility.md) | GET | `/member-eligibilities/{memberId}` |

エラー応答は [共通Problem Details契約](../PROBLEM_DETAILS.md)（`application/problem+json`、401時の `WWW-Authenticate`）に従う。
