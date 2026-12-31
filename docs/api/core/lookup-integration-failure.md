# 連携失敗照会

| 項目 | 内容 |
| --- | --- |
| サブシステム | 基幹売上基盤（core-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /integration-failures/{failureId}` |
| Audience | `core-api` |
| 必要権限 | `integration.read` |

## 概要

対象groupの失敗最小メタデータと状態。raw payload・秘密値を開示しない。

閉域API。Method Securityで対象/ロールを認可し、基幹専用BFF経由。 [基幹売上詳細設計](../../CORE_SALES_EVENTS.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 従業員専用検証済みトークン |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `failureId` | 文字列 | 必須、最小1文字、最大128文字 | 対象groupの不透明DLT失敗識別子 |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `failureId` | 文字列 | 不透明失敗ID、必須、最小1文字、最大128文字 |
| 2 | `consumerGroup` | 文字列 | 対象Consumer group、必須、`core-sales-v1` / `point-ledger-v1` |
| 3 | `eventId` | 文字列 / null | 元イベントID、必須 |
| 4 | `eventType` | 文字列 / null | 元イベント種別、必須 |
| 5 | `originalTopic` | 文字列 | 元Topic、必須、最小1文字、最大100文字 |
| 6 | `originalPartition` | 整数 | 元partition、必須、int64、0以上、9007199254740991以下 |
| 7 | `originalOffset` | 整数 | 元offset、必須、int64、0以上、9007199254740991以下 |
| 8 | `failureCode` | 文字列 | 安全な失敗分類、必須、最小1文字、最大64文字 |
| 9 | `failedAt` | 文字列 | 失敗時刻、必須、date-time |
| 10 | `status` | 文字列 | リソース状態、必須、`OPEN` / `REPLAY_PENDING` / `RESOLVED` |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 成功 |
| `400` | 検索/入力形式不正 |
| `401` | 認証不能 |
| `403` | 対象/権限不許可 |
| `404` | 存在なしまたは開示不可 |
| `422` | 入力/業務制約違反 |
| `429` | 制限 |
| `503` | 基幹/ブローカー依存障害 |

### 200 OK

```json
{
  "failureId": "failed-event-001",
  "consumerGroup": "core-sales-v1",
  "eventId": "55555555-5555-4555-8555-555555555555",
  "eventType": "OrderShipped",
  "originalTopic": "retail.ec.order-events.v1",
  "originalPartition": 0,
  "originalOffset": 123,
  "failureCode": "COST_NOT_FOUND",
  "failedAt": "2026-12-30T10:00:00Z",
  "status": "OPEN"
}
```

### 403 Forbidden（エラー例）

Content-Type: `application/problem+json`（[共通エラー契約](../PROBLEM_DETAILS.md)）

```json
{
  "type": "about:blank",
  "title": "Forbidden",
  "status": 403,
  "detail": "The requested operation is not permitted.",
  "instance": "urn:uuid:18bdaab1-e51a-4e4a-b1d0-95a3004a7b7e",
  "code": "FORBIDDEN",
  "correlationId": "request-example-001"
}
```

エラーコード名は設計候補。原価やPII、生tokenをログに出力しない。

[OpenAPI定義書](../core.openapi.json) ／ [基幹API一覧](README.md)


内部offsetはKafkaの非負longとして保持し、公開上限超過時は既存Error形の明示失敗（丸め・切捨て・文字列化なし）。元offset・監査/再投入照合は不変。[共通契約](../../ORDER_EVENT_ID_CONTRACT.md)の422 `NUMERIC_RANGE_EXCEEDED` を設計候補とする。
