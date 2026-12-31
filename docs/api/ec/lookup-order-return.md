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
| `refundAmount` | 整数 / null | 必須 | 金融確定返金額、未確定null（該当送料を含む） |
| `inventoryReturnState` | 文字列 | 必須、`NOT_REQUIRED` / `WAITING` / `PENDING` / `COMPLETED` / `FAILED` | 入庫結果 |
| `version` | 整数 | 必須、最小0 | 状態版 |
| `requestedAt` | 文字列 | 必須、date-time | 受付時刻 |
| `decidedAt` | 文字列 / null | 必須、date-timeまたはnull | 検品・承認/却下の決定時刻 |
| `lines[].lineId` | 文字列 | 必須、uuid | 返品自身の永続明細ID |
| `lines[].originalShipmentId` | 文字列 | 必須、uuid | 元確定出荷ID |
| `lines[].originalLineId` | 文字列 | 必須、uuid | 元出荷PRODUCT明細ID（元注文明細IDや返品明細IDとは別） |
| `lines[].requestedQuantity` | 整数 | 必須、1〜9007199254740991 | 申請数量 |
| `lines[].approvedQuantity`, `resellableQuantity` | 整数 / null | 必須、0〜9007199254740991、未確定null | 承認・再販可数量 |
| `lines[].allocatedGrossAmount`, `allocatedPointDiscountAmount`, `allocatedChargeAmount`, `allocatedTaxAmount`, `allocatedNetAmount` | 整数 / null | 必須、0〜9007199254740991、未固定null | 元取引の固定値引前税込・ポイント値引・値引後税込・税・税抜の返品配賦額 |
| `lines[].allocatedUsedPoints`, `allocatedEarnedPoints` | 整数 / null | 必須、0〜9007199254740991、未固定null | 元使用ポイントの返還・元付与ポイントの取消配賦 |
| `lines[].firstUnitOrdinal` | 整数 / null | 必須、1〜9007199254740991、未固定null | 金融開始時に固定する元明細の最初の数量通番 |

本人/権限スタッフに返品自身の全業務明細と決定時刻を返す。元出荷IDと元明細IDは組で参照し、返品自身の明細IDとは区別する。金融開始時に固定する配賦は未固定なら全項目null、固定後は元取引の値を返す（正の額または0、金融確定前の配賦は返金成功ではない）。値引後税込配賦額＝税込配賦額−ポイント値引配賦額＝税抜配賦額＋税額、使用返還ptと付与取消ptは元配賦の金融順序を維持する。再計算・負符号への変換はしない。送料は元出荷の別行の既存返金条件に従い、商品返品明細に架空送料行は加えない。`refundAmount` は金融確定額（該当する送料返金を含む）で、未確定null。従来の本人/対象/ケース認可とPII制限を維持し、操作者・会員ID・ケース参照・内部検品理由/操作キー・PSP参照・処理権は返さない。通常表示の取捨選択はBFF。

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
  "state": "REFUNDED",
  "lines": [
    {
      "lineId": "018f0000-0000-7000-8000-000000000009",
      "originalShipmentId": "88888888-8888-4888-8888-888888888888",
      "originalLineId": "018f0000-0000-7000-8000-000000000006",
      "requestedQuantity": 1,
      "approvedQuantity": 1,
      "resellableQuantity": 1,
      "allocatedGrossAmount": 1000,
      "allocatedPointDiscountAmount": 100,
      "allocatedChargeAmount": 900,
      "allocatedTaxAmount": 82,
      "allocatedNetAmount": 818,
      "allocatedUsedPoints": 100,
      "allocatedEarnedPoints": 8,
      "firstUnitOrdinal": 1
    }
  ],
  "reason": "都合による返品",
  "refundAmount": 900,
  "inventoryReturnState": "PENDING",
  "version": 4,
  "requestedAt": "2026-12-30T11:00:00Z",
  "decidedAt": "2026-12-30T12:00:00Z"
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
