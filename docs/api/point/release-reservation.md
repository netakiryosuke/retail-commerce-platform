# ポイント予約解除

| 項目 | 内容 |
| --- | --- |
| サブシステム | ポイント基盤（point-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /point-reservations/{reservationId}` |
| Audience | `point-internal` |
| 必要権限 | `ec.point.reserve` |

## 概要

PATCHはRELEASED遷移だけ。CHECKOUT_COMPENSATION（注文未成立）、ORDER_CANCELLED（注文ID必須）、[ECの用途限定M2M照会](../ec/lookup-point-reservation-context.md) で対象試行と正規注文ID、永続的な非成立/取消決定を照合し、成立済を未成立補償で解除しない。期限後の旧世代分は即時失効。消費済との競合409。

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
| 1 | `reservationId` | 文字列 | 必須、uuid | 対象の内部ID |

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `status` | 文字列 | 必須、`RELEASED` | リソース状態 |
| 2 | `reason` | 文字列 | 必須、`CHECKOUT_COMPENSATION` / `ORDER_CANCELLED` | reason |
| 3 | `orderId` | 文字列 / null | 任意 | 対応注文ID（未成立時null） |

#### リクエスト例

```json
{
  "status": "RELEASED",
  "reason": "CHECKOUT_COMPENSATION",
  "orderId": null
}
```

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `id` | 文字列 | リソースID、必須、uuid |
| 2 | `memberId` | 文字列 | 内部会員ID、必須、uuid |
| 3 | `checkoutId` | 文字列 | Checkout ID、必須、uuid |
| 4 | `attemptId` | 文字列 | 決済試行ID、必須、uuid |
| 5 | `orderId` | 文字列 / null | 対応注文ID（未成立時null）、必須 |
| 6 | `points` | 整数 | ポイント数、必須、int64、1以上、9007199254740991以下 |
| 7 | `status` | 文字列 | リソース状態、必須、`HELD` / `CONSUMED` / `RELEASED` |
| 8 | `version` | 整数 | リソース版、必須、int64、0以上、9007199254740991以下 |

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
  "id": "11111111-1111-4111-8111-111111111111",
  "memberId": "22222222-2222-4222-8222-222222222222",
  "checkoutId": "33333333-3333-4333-8333-333333333333",
  "attemptId": "44444444-4444-4444-8444-444444444444",
  "orderId": null,
  "points": 100,
  "status": "RELEASED",
  "version": 1
}
```

### 403 Forbidden（エラー例）

```json
{
  "code": "FORBIDDEN",
  "correlationId": "request-example-001"
}
```

エラーに生token/PIIを含めない。エラーコード名は設計候補。

[OpenAPI定義書](../point.openapi.json) ／ [ポイントAPI一覧](README.md)
