# 復旧対象照会

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /recovery-operations/{operationId}` |
| Audience | `ec-api` |
| 必要権限 | `recovery.read`（対象・actor権限を追加確認） |
| UC | 63 |

## 概要

操作正本状態、結果不明/次回追跡。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `operationId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `kind` | 文字列 | 必須 | 用途コード |
| `state` | 文字列 | 必須、`PENDING` / `UNKNOWN` / `RETRYING` / `SUCCEEDED` / `FAILED` | 復旧状態 |
| `nextAttemptAt` | 文字列 / null | 必須 |  |
| `attemptCount` | 整数 | 必須、最小0 | 試行回数 |
| `lastErrorCode` | 文字列 / null | 必須 |  |

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 200 | 成功 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし・開示不可 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

```json
{
  "id": "44444444-4444-4444-8444-444444444444",
  "kind": "AUTHORIZE",
  "state": "UNKNOWN",
  "nextAttemptAt": "2026-12-30T10:15:00Z",
  "attemptCount": 1,
  "lastErrorCode": "TIMEOUT"
}
```

### エラー例

Content-Type: `application/problem+json`（[共通エラー契約](../PROBLEM_DETAILS.md)）

```json
{
  "type": "about:blank",
  "title": "Forbidden",
  "status": 403,
  "detail": "The requested operation is not permitted.",
  "instance": "urn:uuid:18bdaab1-e51a-4e4a-b1d0-95a3004a7b7e",
  "code": "FORBIDDEN",
  "correlationId": "example-001"
}
```

[OpenAPI](../ec.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../EC_API_ERD_USECASES.md)
