# 取引受付閉鎖照会

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /member-transaction-closures/{requestId}` |
| Audience | `ec-api` |
| 必要権限 | `member.ec.closure` または `point.ec.closure.read`（ポイントは静穏照会専用） |
| UC | 59 |

## 概要

会員M2M、同一退会依頼結果/静穏参照。ポイント基盤M2Mは依頼ID・memberId・状態・静穏参照の確認専用。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `requestId` | 文字列 | 必須、uuid | 対象ID |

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
| `requestId` | 文字列 | 必須、uuid | 会員退会受付ID |
| `memberId` | 文字列 | 必須、uuid | 旧会員ID |
| `status` | 文字列 | 必須、`PREPARED` / `COMMITTED` / `ABORTED` / `REJECTED` | 状態 |
| `quiescenceRef` | 文字列 / null | 必須 |  |
| `updatedAt` | 文字列 | 必須、date-time | 更新時刻 |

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
