# 取引受付閉鎖確定・取引受付閉鎖準備取消

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /member-transaction-closures/{requestId}` |
| Audience | `ec-api` |
| 必要権限 | `member.ec.closure`（対象・actor権限を追加確認） |
| UC | 60 / 61 |

## 概要

旧会員の恒久新規購入拒否、カード/住所削除を追跡。 未確定準備の取消のみ。確定後の復活不可。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| Content-Type | 文字列 | 必須、application/merge-patch+json | 形式 |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `requestId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `status` | 文字列 | 必須、`COMMITTED` / `ABORTED` | 確定/取消 |

#### リクエスト例

```json
{
  "status": "COMMITTED"
}
```

## レスポンス

### 正常系 ResponseHeader

なし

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
| 200 | 成功 |
| 202 | 操作受付・結果確認中 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし・開示不可 |
| 409 | 状態・不足・冪等競合 |
| 412 | 版の不一致 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

```json
{
  "requestId": "11111111-1111-4111-8111-111111111111",
  "memberId": "33333333-3333-4333-8333-333333333333",
  "status": "COMMITTED",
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
