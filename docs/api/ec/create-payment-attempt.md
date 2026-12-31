# 決済試行開始

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /checkouts/{checkoutId}/payment-attempts` |
| Audience | `ec-api` |
| 必要権限 | `customer.checkout`（対象・actor権限を追加確認） |
| UC | 41 |

## 概要

金額固定、PSP/pt予約/正式引当、Order原子成立/状態確認。非ゼロ請求時は本人支払手段と模擬確認が必須、0円は両方なし。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| If-Match | 文字列 | 必須 | 対象の強いETag（作成された子取引では親Checkout/Order版） |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `checkoutId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `methodId` | 文字列 | 任意、uuid | 支払手段ID（請求額0円は省略） |
| `mockConfirmation` | 文字列 | 任意、`CONFIRM_FIXTURE` | 模擬確認のみ |

#### リクエスト例

```json
{
  "methodId": "44444444-4444-4444-8444-444444444444",
  "mockConfirmation": "CONFIRM_FIXTURE"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/checkouts/{checkoutId}/payment-attempts/{attemptId} |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `checkoutId` | 文字列 | 必須、uuid | Checkout ID |
| `state` | 文字列 | 必須、`AUTHORIZE_PENDING` / `UNKNOWN` / `AUTHORIZED` / `FINALIZING` / `ACCEPTED` / `VOID_PENDING` / `VOIDED` / `FAILED` | 試行状態 |
| `chargeAmount` | 整数 | 必須、最小0 | 固定請求総額 |
| `usedPoints` | 整数 | 必須、最小0 | 使用pt |
| `orderId` | 文字列 / null | 必須 |  |
| `failureCode` | 文字列 / null | 必須 |  |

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
  "id": "55555555-5555-4555-8555-555555555555",
  "checkoutId": "33333333-3333-4333-8333-333333333333",
  "state": "ACCEPTED",
  "chargeAmount": 1200,
  "usedPoints": 100,
  "orderId": "77777777-7777-4777-8777-777777777777",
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

[OpenAPI](../ec.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../EC_API_ERD_USECASES.md)
