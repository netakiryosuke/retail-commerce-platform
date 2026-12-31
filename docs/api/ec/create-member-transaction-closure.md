# 取引受付閉鎖準備

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /member-transaction-closures` |
| Audience | `ec-api` |
| 必要権限 | `member.ec.closure`（対象・actor権限を追加確認） |
| UC | 58 |

## 概要

会員基盤M2M、同会員の未完了取引競合を排他。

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
| `requestId` | 文字列 | 必須、uuid | 会員退会受付ID |
| `memberId` | 文字列 | 必須、uuid | 旧会員ID |

#### リクエスト例

```json
{
  "requestId": "11111111-1111-4111-8111-111111111111",
  "memberId": "33333333-3333-4333-8333-333333333333"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/member-transaction-closures/{requestId} |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `requestId` | 文字列 | 必須、uuid | 会員退会受付ID |
| `memberId` | 文字列 | 必須、uuid | 旧会員ID |
| `status` | 文字列 | 必須、`PREPARED` / `COMMITTED` / `ABORTED` / `REJECTED` | 状態 |
| `quiescenceRef` | 文字列 / null | 必須 |  |
| `updatedAt` | 文字列 | 必須、date-time | 更新時刻 |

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
  "requestId": "11111111-1111-4111-8111-111111111111",
  "memberId": "33333333-3333-4333-8333-333333333333",
  "status": "PREPARED",
  "quiescenceRef": "demo-quiescence",
  "updatedAt": "2026-12-30T10:00:00Z"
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
