# 売上確定結果検索

| 項目 | 内容 |
|---|---|
| サブシステム | 模擬PSP（mock-psp） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /captures` |
| Audience | `psp-api` |
| 必要権限 | `psp.capture.read` |

## 概要

元与信exact、最大1件。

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
| `authorizationId` | 文字列 | 必須、uuid | exact参照 |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

`acceptedAt` は初回の実受付時刻であり、予定確定時刻ではない。冪等再送・状態の実効化で変えない。PENDINGでは `completedAt` と `failureCode` はNULLのまま、内部の予定outcome/時刻/将来失敗コードは返さない。確定済みの場合は `acceptedAt <= completedAt`。

配列（各要素は下記）

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | capture ID |
| `authorizationId` | 文字列 | 必須、uuid | 元与信ID |
| `amount` | 整数 | 必須、1〜9007199254740991 | capture額 |
| `currency` | 固定値 | 必須、`JPY` | 通貨 |
| `state` | 文字列 | 必須、`PENDING` / `SUCCEEDED` / `FAILED` | 外部取引状態 |
| `acceptedAt` | 文字列 | 必須、date-time | 初回受理時刻（全状態で非NULL） |
| `completedAt` | 文字列 / null | 必須 |  |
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
    "id": "33333333-3333-4333-8333-333333333333",
    "authorizationId": "55555555-5555-4555-8555-555555555555",
    "amount": 1000,
    "currency": "JPY",
    "state": "SUCCEEDED",
    "acceptedAt": "2026-12-30T10:00:00Z",
    "completedAt": "2026-12-30T10:00:00Z",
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
