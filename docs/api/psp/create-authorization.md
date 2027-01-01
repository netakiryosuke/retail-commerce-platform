# オーソリ要求

| 項目 | 内容 |
|---|---|
| サブシステム | 模擬PSP（mock-psp） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /authorizations` |
| Audience | `psp-api` |
| 必要権限 | `psp.authorize` |

## 概要

正額JPY、商店/顧客/手段、mock token。一意試行。拒否も記録作成。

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
| `methodId` | 文字列 | 必須、uuid | 手段ID |
| `merchantAttemptId` | 文字列 | 必須、uuid | ECの固定試行ID |
| `amount` | 整数 | 必須、1〜9007199254740991 | 請求額・1以上の整数円 |
| `currency` | 固定値 | 必須、`JPY` | 通貨 |
| `verificationToken` | 文字列 | 必須、1〜128文字 | 模擬確認opaque token |

#### リクエスト例

```json
{
  "customerId": "11111111-1111-4111-8111-111111111111",
  "methodId": "33333333-3333-4333-8333-333333333333",
  "merchantAttemptId": "66666666-6666-4666-8666-666666666666",
  "amount": 1000,
  "currency": "JPY",
  "verificationToken": "mock-verification-fixture-only-example"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成リソースURI、必須 |

### 正常系 ResponseBody

認可済みの与信に固定された元支払手段IDを返す。別resourceの支払手段詳細/取消/capture、内部merchant・版・予定結果/時刻/期限や確認tokenは含めない。元IDだけで別resourceの読取権限を得ることはない。PENDINGでは `authorizedAt`・`expiresAt`・`failureCode` はNULL。

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | オーソリID |
| `paymentMethodId` | 文字列 | 必須、uuid | 当該与信に受理時から固定した支払手段ID |
| `merchantAttemptId` | 文字列 | 必須、uuid | EC試行ID |
| `amount` | 整数 | 必須、1〜9007199254740991 | 与信額 |
| `currency` | 固定値 | 必須、`JPY` | 通貨 |
| `state` | 文字列 | 必須、`PENDING` / `AUTHORIZED` / `DECLINED` / `EXPIRED` / `VOID_PENDING` / `VOIDED` / `CAPTURE_PENDING` / `CAPTURED` | 実効状態 |
| `authorizedAt` | 文字列 / null | 必須 |  |
| `expiresAt` | 文字列 / null | 必須 |  |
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
  "id": "55555555-5555-4555-8555-555555555555",
  "paymentMethodId": "33333333-3333-4333-8333-333333333333",
  "merchantAttemptId": "66666666-6666-4666-8666-666666666666",
  "amount": 1000,
  "currency": "JPY",
  "state": "AUTHORIZED",
  "authorizedAt": "2026-12-30T10:00:00Z",
  "expiresAt": "2027-01-06T10:00:00Z",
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
