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
| `content` | OrderReturn[] | 必須、最小0件、最大100件 |  |
| `number` | 整数 | 必須、最小0 | ページ番号 |
| `size` | 整数 | 必須、最小1 | ページサイズ |
| `totalElements` | 整数 | 必須、最小0 | 全件数 |
| `totalPages` | 整数 | 必須、最小0 | 総ページ数 |

contentの各OrderReturnは[返品照会の共通レスポンス](lookup-order-return.md#正常系-responsebody)と同じ。decidedAtと返品自身・元出荷明細参照、固定配賦を含む。未確定配賦はnullであり確定0とは区別する。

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
