# 返品依頼検索

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /order-returns` |
| Audience | `ec-api` |
| 必要権限 | `return.read`（対象・actor権限を追加確認） |
| UC | 50 |

## 概要

本人/スタッフ、受付/返金状態。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Verified-Case-Ref | 文字列 | 条件付き | 退会済み/例外窓口の本人確認済みケース |

### PathParameters

なし

### QueryParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `orderId` | 文字列 | 任意、uuid | 注文ID |
| `status` | 文字列 | 任意 | 返品状態 |
| `page` | 整数 | 任意、最小0 | ページ番号 |
| `size` | 整数 | 任意、最小1 | ページサイズ |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `content` | OrderReturn[] | 必須、最小0件、最大100件 | [単一返品と同じ全業務属性](lookup-order-return.md#正常系-responsebody)（決定時刻・全明細・固定配賦を含む） |
| `number` | 整数 | 必須、最小0 | ページ番号 |
| `size` | 整数 | 必須、最小1 | ページサイズ |
| `totalElements` | 整数 | 必須、最小0 | 全件数 |
| `totalPages` | 整数 | 必須、最小0 | 総ページ数 |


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
  "content": [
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
  ],
  "number": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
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
