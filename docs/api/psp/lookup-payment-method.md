# 支払手段照会

| 項目 | 内容 |
|---|---|
| サブシステム | 模擬PSP（mock-psp） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /payment-customers/{customerId}/payment-methods/{methodId}` |
| Audience | `psp-api` |
| 必要権限 | `psp.method.read` |

## 概要

商店と顧客所属照合。

EC backend M2M限定・商店/対象所属を検証。実カード情報・実課金を扱わない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `customerId` | 文字列 | 必須、uuid | 対象ID |
| `methodId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

固定模擬fixture選択子（`mockInstrumentCode` / `instrumentCode`）はレスポンスに含めない。模擬ブランド/末尾4桁は既存の表示値であり、実カード情報・確認token・内部予定結果は返さない。

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | 模擬支払手段ID |
| `customerId` | 文字列 | 必須、uuid | PSP顧客ID |
| `state` | 文字列 | 必須、`ACTIVE` / `INACTIVE` | 手段状態 |
| `brand` | 文字列 | 必須、1〜128 Unicodeコードポイント | 模擬ブランド |
| `lastFour` | 文字列 | 必須、ASCII数字4桁（先頭ゼロ保持） | 模擬末尾4桁（実番号なし） |
| `createdAt` | 文字列 | 必須、date-time | 作成時刻 |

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
{
  "id": "33333333-3333-4333-8333-333333333333",
  "customerId": "11111111-1111-4111-8111-111111111111",
  "state": "ACTIVE",
  "brand": "MOCK VISA",
  "lastFour": "0001",
  "createdAt": "2026-12-30T10:00:00Z"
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
