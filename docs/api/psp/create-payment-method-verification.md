# 模擬カード確認発行

| 項目 | 内容 |
|---|---|
| サブシステム | 模擬PSP（mock-psp） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /payment-method-verifications` |
| Audience | `psp-api` |
| 必要権限 | `psp.method.verify` |

## 概要

EC M2Mのみ、模擬確認、5分、一回限り使用、ご本人確認はEC。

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
| `customerId` | 文字列 | 必須、uuid | PSP顧客ID |
| `methodId` | 文字列 | 必須、uuid | 支払手段ID |
| `confirmation` | 固定値 | 必須、`CONFIRM_FIXTURE` | 模擬確認（実CVCなし） |

#### リクエスト例

```json
{
  "customerId": "11111111-1111-4111-8111-111111111111",
  "methodId": "33333333-3333-4333-8333-333333333333",
  "confirmation": "CONFIRM_FIXTURE"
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
| `id` | 文字列 | 必須、uuid | 模擬確認ID |
| `verificationToken` | 文字列 | 必須、1〜128文字 | 短期模擬opaque token、生値保存不可 |
| `expiresAt` | 文字列 | 必須、date-time | 確認期限 |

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
  "verificationToken": "mock-verification-fixture-only-example",
  "expiresAt": "2026-12-30T10:05:00Z"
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
