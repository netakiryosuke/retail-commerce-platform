# 期限延長

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /inventory-reservation-extensions` |
| Audience | `inventory-api` |
| 必要権限 | `ec.inventory.extend` |

## 概要

有効HELDのみ、同一試行1件、最初の期限から上限20分・残り5分を確保。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須、16〜128文字 | 同一主体・操作、別入力409 |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `reservationId` | 文字列 | 必須、uuid | 引当ID |
| `attemptId` | 文字列 | 必須、uuid | 決済試行ID |

#### リクエスト例

```json
{
  "reservationId": "22222222-2222-4222-8222-222222222222",
  "attemptId": "55555555-5555-4555-8555-555555555555"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成リソースURI、必須 |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | 延長操作ID |
| `reservationId` | 文字列 | 必須、uuid | 予約ID |
| `attemptId` | 文字列 | 必須、uuid | 試行ID |
| `extended` | 真偽値 | 必須 | 期限を変更したか |
| `expiresAt` | 文字列 | 必須、date-time | 確定期限 |
| `evaluatedAt` | 文字列 | 必須、date-time | 初回評価時刻 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 201 | 作成 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし |
| 409 | 状態・不足・冪等競合 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 201 正常例

```json
{
  "id": "44444444-4444-4444-8444-444444444444",
  "reservationId": "22222222-2222-4222-8222-222222222222",
  "attemptId": "55555555-5555-4555-8555-555555555555",
  "extended": true,
  "expiresAt": "2026-12-30T10:19:00Z",
  "evaluatedAt": "2026-12-30T10:14:00Z"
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

[OpenAPI](../inventory.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../INVENTORY_API_ERD_USECASES.md)
