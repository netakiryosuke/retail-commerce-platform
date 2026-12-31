# 連携イベント手動再投入

| 項目 | 内容 |
| --- | --- |
| サブシステム | 基幹売上基盤（core-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /integration-replays` |
| Audience | `core-api` |
| 必要権限 | `integration.replay` |

## 概要

担当者が原因解消後、対象group権限/MFA再確認・理由・冪等キーで再投入リソースを作成。元topic/key/eventId/payload不変。再投入受付と計上完了は別。競合や既に回復済み処理は状態に従い拒否または冪等。

閉域API。Method Securityで対象/ロールを認可し、基幹専用BFF経由。 [基幹売上詳細設計](../../CORE_SALES_EVENTS.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 従業員専用検証済みトークン |
| 2 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同じ主体/操作の一意キー |
| 3 | `Content-Type` | 文字列 | 必須、application/json | リクエスト形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `failureId` | 文字列 | 必須、最小1文字、最大128文字 | 不透明失敗ID |
| 2 | `reasonCode` | 文字列 | 必須、最小1文字、最大64文字 | 再投入理由コード |

#### リクエスト例

```json
{
  "failureId": "failed-event-001",
  "reasonCode": "COST_RESTORED"
}
```

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `Location` | 文字列 | 再投入処理状態リソースURI、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `replayId` | 文字列 | 再投入リソースID、必須、uuid |
| 2 | `failureId` | 文字列 | 不透明失敗ID、必須、最小1文字、最大128文字 |
| 3 | `consumerGroup` | 文字列 | 対象Consumer group、必須、`core-sales-v1` / `point-ledger-v1` |
| 4 | `status` | 文字列 | リソース状態、必須、`ACCEPTED` / `PUBLISHED` / `CONFIRMED` / `FAILED` |
| 5 | `createdAt` | 文字列 | 受付時刻、必須、date-time |
| 6 | `updatedAt` | 文字列 | 更新時刻、必須、date-time |
| 7 | `resultCode` | 文字列 | 処理結果コード、任意、最小1文字、最大64文字 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `202` | 再投入受付 |
| `400` | 検索/入力形式不正 |
| `401` | 認証不能 |
| `403` | 対象/権限不許可 |
| `404` | 存在なしまたは開示不可 |
| `409` | 状態・冪等キー競合 |
| `422` | 入力/業務制約違反 |
| `429` | 制限 |
| `503` | 基幹/ブローカー依存障害 |

### 202 Accepted

```json
{
  "replayId": "66666666-6666-4666-8666-666666666666",
  "failureId": "failed-event-001",
  "consumerGroup": "core-sales-v1",
  "status": "ACCEPTED",
  "createdAt": "2026-12-30T10:00:00Z",
  "updatedAt": "2026-12-30T10:00:00Z"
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
