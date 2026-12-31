# 全一部返金

| 項目 | 内容 |
|---|---|
| サブシステム | 模擬PSP（mock-psp） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /refunds` |
| Audience | `psp-api` |
| 必要権限 | `psp.refund` |

## 概要

成功captureの未返金枠内、未確定返金枠も控除。

EC backend M2M限定・商店/対象所属を検証。実カード情報・実課金を扱わない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須、16〜128文字 | 同一商店・操作、別入力409 |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `captureId` | 文字列 | 必須、uuid | 元capture ID |
| `merchantRefundReference` | 文字列 | 必須、uuid | EC永続返金操作ID |
| `amount` | 整数 | 必須、1〜9007199254740991 | 返金額 |
| `currency` | 固定値 | 必須、`JPY` | 通貨 |

#### リクエスト例

```json
{
  "captureId": "33333333-3333-4333-8333-333333333333",
  "merchantRefundReference": "22222222-2222-4222-8222-222222222222",
  "amount": 400,
  "currency": "JPY"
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
| `id` | 文字列 | 必須、uuid | 返金ID |
| `captureId` | 文字列 | 必須、uuid | 元capture ID |
| `merchantRefundReference` | 文字列 | 必須、uuid | EC返金操作ID |
| `amount` | 整数 | 必須、1〜9007199254740991 | 返金額 |
| `currency` | 固定値 | 必須、`JPY` | 通貨 |
| `state` | 文字列 | 必須、`PENDING` / `SUCCEEDED` / `FAILED` | 外部取引状態 |
| `completedAt` | 文字列 / null | 必須 |  |
| `failureCode` | 文字列 / null | 必須、非NULL時1〜128 Unicodeコードポイント | 許可された失敗コード |

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 201 | 作成 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なしまたは未観測 |
| 409 | 状態・上限・冪等競合 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 201 正常例

```json
{
  "id": "44444444-4444-4444-8444-444444444444",
  "captureId": "33333333-3333-4333-8333-333333333333",
  "merchantRefundReference": "22222222-2222-4222-8222-222222222222",
  "amount": 400,
  "currency": "JPY",
  "state": "SUCCEEDED",
  "completedAt": "2026-12-30T10:00:00Z",
  "failureCode": null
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

[OpenAPI](../psp.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../PSP_API_ERD_USECASES.md)
