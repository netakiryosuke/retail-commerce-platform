# 基幹売上基盤 API定義書

#19 POレビュー候補。[OpenAPI 3.1](../core.openapi.json) ／ [詳細設計](../../CORE_SALES_EVENTS.md)。原価参照は商品マスタの /sku-costs 契約（#116）、注文イベントは [Kafka schema](../../events/order-event.v1.schema.json)。

正本IDの `uuid` は[共通契約 #155](../../ORDER_EVENT_ID_CONTRACT.md)の小文字・ハイフン付き36字。既存外部ID・業務キー・相関ID・コードはそれぞれの既存文字列契約を維持する。

| API | Method | Endpoint |
| --- | --- | --- |
| [売上レポート検索](list-sales-reports.md) | GET | `/sales-reports` |
| [原価・想定粗利レポート検索](list-sales-margin-reports.md) | GET | `/sales-margin-reports` |
| [売上・返品伝票検索](list-sales-documents.md) | GET | `/sales-documents` |
| [売上・返品伝票照会](lookup-sales-document.md) | GET | `/sales-documents/{documentId}` |
| [連携失敗検索](list-integration-failures.md) | GET | `/integration-failures` |
| [連携失敗照会](lookup-integration-failure.md) | GET | `/integration-failures/{failureId}` |
| [連携イベント手動再投入](create-integration-replay.md) | POST | `/integration-replays` |
| [再投入処理照会](lookup-integration-replay.md) | GET | `/integration-replays/{replayId}` |

エラー応答は [共通Problem Details契約](../PROBLEM_DETAILS.md)（`application/problem+json`、401時の `WWW-Authenticate`）に従う。
