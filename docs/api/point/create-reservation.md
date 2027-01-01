# ポイント予約

| 項目 | 内容 |
| --- | --- |
| サブシステム | ポイント基盤（point-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /point-reservations` |
| Audience | `point-internal` |
| 必要権限 | `ec.point.reserve` |

## 概要

ECが購入受付・固定使用pt・試行を同一TXで永続化した後に同期予約を要求する。ポイント基盤は認証済み用途限定EC命令を信頼（ECへ逆照会しない）、新規予約時の最新本会員資格・自己の口座/残高/期限・対象試行/作成元と同一キーを検証。成功または確定業務拒否を同一口座TXで永続化し、同じキーの再送・遅延要求は既存結果を覆さない。依存不明は確定拒否にしない。

閉域API。Method Securityで対象・用途を認可。BFF以外のブラウザ接続はなし。 [ポイント基盤詳細設計](../../POINT_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別検証済みトークン |
| 2 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同じ主体・操作に対して一意。異なる内容は409。 |
| 3 | `Content-Type` | 文字列 | 必須、application/json | リクエスト形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 必須、uuid | 内部会員ID |
| 2 | `checkoutId` | 文字列 | 必須、uuid | Checkout ID |
| 3 | `attemptId` | 文字列 | 必須、uuid | 決済試行ID |
| 4 | `points` | 整数 | 必須、int64、1以上、9007199254740991以下 | ポイント数 |

#### リクエスト例

```json
{
  "memberId": "22222222-2222-4222-8222-222222222222",
  "checkoutId": "33333333-3333-4333-8333-333333333333",
  "attemptId": "44444444-4444-4444-8444-444444444444",
  "points": 100
}
```

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `Location` | 文字列 | 作成リソースURI、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `id` | 文字列 | リソースID、必須、uuid |
| 2 | `memberId` | 文字列 | 内部会員ID、必須、uuid |
| 3 | `checkoutId` | 文字列 | Checkout ID、必須、uuid |
| 4 | `attemptId` | 文字列 | 決済試行ID、必須、uuid |
| 5 | `orderId` | 文字列 / null | 対応注文ID（未成立時null）、必須、非null時は標準uuid（小文字36字） |
| 6 | `points` | 整数 | 保証された使用ポイント数r（Domain amount）、必須、int64、1以上、9007199254740991以下 |
| 7 | `protectedPrincipal` | 整数 | 実在保護原資c、必須、int64、0以上、9007199254740991以下、points以下、HELD以外は0 |
| 8 | `reservedAt` | 文字列 | サーバー確定の不変の予約日時、必須、date-time |
| 9 | `epoch` | 整数 | 予約が属する不変の期限世代、必須、int64、1以上、9007199254740991以下 |
| 10 | `status` | 文字列 | リソース状態（Domain state）、必須、`HELD` / `CONSUMED` / `RELEASED` |
| 11 | `version` | 整数 | リソース版、必須、int64、0以上、9007199254740991以下 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `201` | 作成 |
| `400` | 構文/形式不正 |
| `401` | 認証不能 |
| `403` | 対象/役割/用途不許可 |
| `404` | 対象なし・開示不可 |
| `409` | 状態・冪等キー競合 |
| `422` | 業務拒否・入力不正 |
| `429` | 制限 |
| `503` | 依存障害・結果不明 |

### 201 Created

```json
{
  "id": "11111111-1111-7111-8111-111111111111",
  "memberId": "22222222-2222-4222-8222-222222222222",
  "checkoutId": "33333333-3333-4333-8333-333333333333",
  "attemptId": "44444444-4444-4444-8444-444444444444",
  "orderId": null,
  "points": 100,
  "protectedPrincipal": 100,
  "reservedAt": "2026-12-30T10:00:00Z",
  "epoch": 1,
  "status": "HELD",
  "version": 0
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
