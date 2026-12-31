# ポイント基盤 API定義書

#17 設計レビュー候補。[OpenAPI 3.1](../point.openapi.json) ／ [詳細設計](../../POINT_API_ERD_USECASES.md)

正本IDの `uuid` は[共通契約 #155](../../ORDER_EVENT_ID_CONTRACT.md)の小文字・ハイフン付き36字。既存外部ID・業務キー・相関ID・コードはそれぞれの既存文字列契約を維持する。

| API | Method | Endpoint |
| --- | --- | --- |
| [ポイント残高照会](lookup-account.md) | GET | `/point-accounts/{memberId}` |
| [ポイント履歴検索](list-transactions.md) | GET | `/point-transactions` |
| [ポイント手動調整](create-adjustment.md) | POST | `/point-transactions` |
| [ポイント履歴照会](lookup-transaction.md) | GET | `/point-transactions/{transactionId}` |
| [ポイント予約検索](list-reservations.md) | GET | `/point-reservations` |
| [ポイント予約](create-reservation.md) | POST | `/point-reservations` |
| [ポイント予約照会](lookup-reservation.md) | GET | `/point-reservations/{reservationId}` |
| [ポイント予約解除](release-reservation.md) | PATCH | `/point-reservations/{reservationId}` |
| [ポイント付与ルール検索](list-earn-rules.md) | GET | `/point-earn-rules` |
| [ポイント付与ルール版登録](create-earn-rule.md) | POST | `/point-earn-rules` |
| [ポイント付与ルール照会](lookup-earn-rule.md) | GET | `/point-earn-rules/{ruleId}` |
| [ポイント付与ルール将来版更新](update-future-earn-rule.md) | PATCH | `/point-earn-rules/{ruleId}` |
| [ポイント口座閉鎖準備](create-point-account-closure.md) | POST | `/point-account-closures` |
| [ポイント口座閉鎖状態照会](lookup-point-account-closure.md) | GET | `/point-account-closures/{requestId}` |
| [ポイント口座閉鎖処理状態更新](update-point-account-closure.md) | PATCH | `/point-account-closures/{requestId}` |

エラー応答は [共通Problem Details契約](../PROBLEM_DETAILS.md)（`application/problem+json`、401時の `WWW-Authenticate`）に従う。
