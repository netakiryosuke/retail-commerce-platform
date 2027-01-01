# オーソリ結果検索

| 項目 | 内容 |
|---|---|
| サブシステム | 模擬PSP（mock-psp） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /authorizations` |
| Audience | `psp-api` |
| 必要権限 | `psp.authorization.read` |

## 概要

試行ID exact、最大1件。0件は未実行の保証でない。

EC backend M2M限定・商店/対象所属を検証。実カード情報・実課金を扱わない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

なし

### QueryParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `merchantAttemptId` | 文字列 | 必須、uuid | exact参照 |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

認可済みの与信に固定された元支払手段IDを返す。別resourceの支払手段詳細/取消/capture、内部merchant・版・予定結果/時刻/期限や確認tokenは含めない。元IDだけで別resourceの読取権限を得ることはない。PENDINGでは `authorizedAt`・`expiresAt`・`failureCode` はNULL。

配列（各要素は下記）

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
| 200 | 成功 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なしまたは未観測 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

```json
[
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
]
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
