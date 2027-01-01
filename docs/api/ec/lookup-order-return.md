# 返品依頼照会

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /order-returns/{returnId}` |
| Audience | `ec-api` |
| 必要権限 | `return.read`（対象・actor権限を追加確認） |
| UC | 52 |

## 概要

本人/権限・ケース、状態・明細。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Verified-Case-Ref | 文字列 | 条件付き | 退会済み/例外窓口の本人確認済みケース |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `returnId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| ETag | 文字列 | 対象版の強いETag、子明細更新は親版を照合 |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `orderId` | 文字列 | 必須、uuid | 元注文ID |
| `state` | 文字列 | 必須、`REQUESTED` / `APPROVED` / `REJECTED` / `CANCELLED` / `REFUND_PENDING` / `REFUNDED` / `COMPLETED` | 状態 |
| `lines` | OrderReturnLine[] | 必須、最小1件、最大100件 |  |
| `reason` | 文字列 | 必須 | 返品理由 |
| `refundAmount` | 整数 / null | 必須 |  |
| `inventoryReturnState` | 文字列 | 必須、`NOT_REQUIRED` / `WAITING` / `PENDING` / `COMPLETED` / `FAILED` | 入庫結果 |
| `version` | 整数 | 必須、最小0 | 状態版 |
| `requestedAt` | 文字列 | 必須、date-time | 受付時刻 |
| `decidedAt` | 文字列 / null | 必須、date-time | 保存済み検品判断時刻、未判断null |

OrderReturnLineの各項目（全項目必須。整数は0〜9007199254740991、requestedQuantityは1以上）。

| 項目名 | 型 | 説明 |
|---|---|---|
| `lineId` | uuid | 返品自身の永続明細ID |
| `originalShipmentId` | uuid | 元確定出荷ID |
| `originalLineId` | uuid | 元出荷PRODUCT明細ID（注文明細IDではない） |
| `requestedQuantity` | 整数 | 希望数量 |
| `approvedQuantity`, `resellableQuantity` | 整数 / null | 承認数量・再販可能数量、未確定null |
| `allocatedGrossAmount`, `allocatedDiscountAmount`, `allocatedChargeAmount` | 整数 / null | 元取引の固定税込額・値引・請求額 |
| `allocatedTaxAmount`, `allocatedNetAmount` | 整数 / null | 元取引の固定税額・税抜額 |
| `allocatedUsedPoints`, `allocatedEarnedPoints` | 整数 / null | 元使用ptの返還予定・元付与ptの取消予定 |

配賦は未確定nullと確定0を区別。refundAmountは確定返金額であり、明細配賦の単純合計とは定義しない。既存の返品理由の公開範囲を維持し、監査主体・ケース・外部操作キーを公開しない。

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
  "id": "99999999-9999-4999-8999-999999999999",
  "orderId": "77777777-7777-4777-8777-777777777777",
  "state": "REQUESTED",
  "lines": [
    {
      "originalLineId": "88888888-8888-4888-8888-888888888888",
      "requestedQuantity": 1,
      "approvedQuantity": null,
      "resellableQuantity": null,
      "lineId": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
      "originalShipmentId": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
      "allocatedGrossAmount": null,
      "allocatedDiscountAmount": null,
      "allocatedChargeAmount": null,
      "allocatedTaxAmount": null,
      "allocatedNetAmount": null,
      "allocatedUsedPoints": null,
      "allocatedEarnedPoints": null
    }
  ],
  "reason": "都合による返品",
  "refundAmount": null,
  "inventoryReturnState": "WAITING",
  "version": 1,
  "requestedAt": "2026-12-30T10:00:00Z",
  "decidedAt": null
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
