# ポイント口座閉鎖処理状態更新

| 項目 | 内容 |
| --- | --- |
| サブシステム | ポイント基盤（point-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /point-account-closures/{requestId}` |
| Audience | `point-internal` |
| 必要権限 | `member.point.withdraw` |

## 概要

PREPARED→COMMITTED/ABORTEDのみ。確定時正負残高精算、旧口座閉鎖。旧IDの再活性化なし。

閉域API。Method Securityで対象・用途を認可。BFF以外のブラウザ接続はなし。 [ポイント基盤詳細設計](../../POINT_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別検証済みトークン |
| 2 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同じ主体・操作に対して一意。異なる内容は409。 |
| 3 | `Content-Type` | 文字列 | 必須、application/merge-patch+json | リクエスト形式 |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `requestId` | 文字列 | 必須、uuid | 対象の内部ID |

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `status` | 文字列 | 必須、`COMMITTED` / `ABORTED` | リソース状態 |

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

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `requestId` | 文字列 | 退会requestId、必須、uuid |
| 2 | `memberId` | 文字列 | 内部会員ID、必須、uuid |
| 3 | `status` | 文字列 | リソース状態、必須、`PREPARED` / `COMMITTED` / `ABORTED` |
| 4 | `updatedAt` | 文字列 | 更新時刻、必須、date-time |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 成功 |
| `400` | 構文/形式不正 |
| `401` | 認証不能 |
| `403` | 対象/役割/用途不許可 |
| `404` | 対象なし・開示不可 |
| `409` | 状態・冪等キー競合 |
| `422` | 業務拒否・入力不正 |
| `429` | 制限 |
| `503` | 依存障害・結果不明 |

### 200 OK

```json
{
  "requestId": "55555555-5555-4555-8555-555555555555",
  "memberId": "22222222-2222-4222-8222-222222222222",
  "status": "COMMITTED",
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

エラーに生token/PIIを含めない。エラーコード名は設計候補。

[OpenAPI定義書](../point.openapi.json) ／ [ポイントAPI一覧](README.md)
