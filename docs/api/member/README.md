# 会員基盤 API定義書

設計レビュー候補（#115）。APIごとにリクエスト、レスポンス、ステータス、具体例を記載します。機械可読仕様は [OpenAPI 3.1](../member.openapi.json)、業務／ERD／ユースケースは [会員詳細設計](../../MEMBER_API_ERD_USECASES.md)。

| 区分 | API | Method | Endpoint |
| --- | --- | --- | --- |
| 顧客 | [仮・直接本登録](register-member.md) | POST | `/me/registrations` |
| 顧客 | [本会員昇格](promote-member.md) | POST | `/me/promotion` |
| 顧客 | [本人会員情報照会](get-own-member.md) | GET | `/me` |
| 顧客 | [本人プロフィール・販促同意変更](update-own-member.md) | PATCH | `/me` |
| 顧客 | [退会確認用の受付番号発行](issue-withdrawal-request.md) | POST | `/me/withdrawal-requests` |
| 顧客 | [本人退会](withdraw-self.md) | POST | `/me/withdrawals` |
| 顧客 | [本人退会依頼の状況](get-own-withdrawal.md) | GET | `/me/withdrawals/{requestId}` |
| 従業員 | [会員コード完全一致検索](search-members.md) | POST | `/admin/members/search` |
| 従業員 | [会員の状態照会](get-member-status.md) | GET | `/admin/members/{ref}/status` |
| 従業員 | [会員の詳細照会](get-member-detail.md) | GET | `/admin/members/{ref}` |
| 従業員 | [本人確認済依頼の代理退会](withdraw-delegated.md) | POST | `/admin/members/{ref}/withdrawals` |
| 従業員 | [本人確認済窓口の退会状況照会](get-delegated-withdrawal.md) | GET | `/admin/members/{ref}/withdrawals/{requestId}` |
| M2M | [ECの検証済顧客主体からmemberId解決](resolve-member.md) | POST | `/internal/resolve` |
| M2M | [購入・ポイント資格の正本照会](get-eligibility.md) | POST | `/internal/eligibility` |
| M2M | [EC checkoutの登録住所候補](get-registered-address.md) | POST | `/internal/registered-address` |
| M2M | [送信直前に確認済通知先を照会](resolve-notification-destination.md) | POST | `/internal/notification-destination` |
