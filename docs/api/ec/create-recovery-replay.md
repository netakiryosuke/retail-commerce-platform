# 手動復旧再試行

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /recovery-replays` |
| Audience | `ec-api` |
| 必要権限 | `recovery.retry`（対象・actor権限を追加確認） |
| UC | 64 |

## 概要

権限/MFA、元の外部冪等キーを維持、任意状態書換なし。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `operationId` | 文字列 | 必須、uuid | 対象復旧操作 |
| `reasonCode` | 文字列 | 必須 | 監査理由 |

#### リクエスト例

```json
{
  "operationId": "44444444-4444-4444-8444-444444444444",
  "reasonCode": "RECOVER"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/recovery-replays/{replayId} |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `operationId` | 文字列 | 必須、uuid | 元操作 |
| `state` | 文字列 | 必須、`ACCEPTED` / `RUNNING` / `CONFIRMED` / `FAILED` | 再試行記録 |
| `createdAt` | 文字列 | 必須、date-time | 受付時刻 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 201 | 作成 |
| 202 | 操作受付・結果確認中 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし・開示不可 |
| 409 | 状態・不足・冪等競合 |
| 412 | 版の不一致 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 201 正常例

```json
{
  "id": "22222222-2222-4222-8222-222222222222",
  "operationId": "44444444-4444-4444-8444-444444444444",
  "state": "ACCEPTED",
  "createdAt": "2026-12-30T10:00:00Z"
}
```

### エラー例

```json
{
  "code": "FORBIDDEN",
  "correlationId": "example-001"
}
```

[OpenAPI](../ec.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../EC_API_ERD_USECASES.md)
