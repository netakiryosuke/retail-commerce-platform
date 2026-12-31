# 決済試行照会

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /checkouts/{checkoutId}/payment-attempts/{attemptId}` |
| Audience | `ec-api` |
| 必要権限 | `customer.checkout`（対象・actor権限を追加確認） |
| UC | 43 |

## 概要

注文ID/確認中/結果、不明なら再請求不可。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `checkoutId` | 文字列 | 必須、uuid | 対象ID |
| `attemptId` | 文字列 | 必須、uuid | 対象ID |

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
  "id": "55555555-5555-4555-8555-555555555555",
  "checkoutId": "33333333-3333-4333-8333-333333333333",
  "state": "UNKNOWN",
  "chargeAmount": 1200,
  "usedPoints": 100,
  "orderId": null,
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
