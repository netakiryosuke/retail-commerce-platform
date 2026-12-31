# 期限延長結果照会

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /inventory-reservation-extensions/{extensionId}` |
| Audience | `inventory-api` |
| 必要権限 | `ec.inventory.reservation.read` |

## 概要

同一延長の結果。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `extensionId` | 文字列 | 必須、uuid | 対象ID |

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
| `id` | 文字列 | 必須、uuid | 延長操作ID |
| `reservationId` | 文字列 | 必須、uuid | 予約ID |
| `attemptId` | 文字列 | 必須、uuid | 試行ID |
| `extended` | 真偽値 | 必須 | 期限を変更したか |
| `expiresAt` | 文字列 | 必須、date-time | 確定期限 |
| `evaluatedAt` | 文字列 | 必須、date-time | 初回評価時刻 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 200 | 成功 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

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
