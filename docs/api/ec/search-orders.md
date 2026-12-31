# 注文検索

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /orders` |
| Audience | `ec-api` |
| 必要権限 | `order.read`（対象・actor権限を追加確認） |
| UC | 44 |

## 概要

本人/権限あるスタッフ、検索結果の個人情報限定。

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
| `status` | 文字列 | 任意 | 注文状態 |
| `from` | 文字列 | 任意、date-time | 成立日時開始 |
| `to` | 文字列 | 任意、date-time | 成立日時終了 |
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
| `content` | Order[] | 必須、最小0件、最大100件 | Order.linesはOrderLine[]。shipmentLineIdは確定出荷商品明細ID、未確定null。 |
| `number` | 整数 | 必須、最小0 | ページ番号 |
| `size` | 整数 | 必須、最小1 | ページサイズ |
| `totalElements` | 整数 | 必須、最小0 | 全件数 |
| `totalPages` | 整数 | 必須、最小0 | 総ページ数 |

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
      "id": "77777777-7777-4777-8777-777777777777",
      "orderNumber": "DEMO-001",
      "state": "ACCEPTED",
      "acceptedAt": "2026-12-30T10:00:00Z",
      "shippedAt": null,
      "lines": [
        {
          "lineId": "44444444-4444-4444-8444-444444444444",
          "skuId": "22222222-2222-4222-8222-222222222222",
          "name": "デモ商品",
          "quantity": 1,
          "grossAmount": 1000,
          "usedPoints": 100,
          "chargeAmount": 900,
          "taxAmount": 81,
          "taxRateBps": 1000,
          "priceVersion": "55555555-5555-4555-8555-555555555555",
          "pointEarnAllowed": true,
          "pointRedeemAllowed": true,
          "shipmentLineId": null
        }
      ],
      "amounts": {
        "grossAmount": 1000,
        "pointDiscountAmount": 100,
        "shippingAmount": 300,
        "chargeAmount": 1200,
        "taxAmount": 109,
        "netAmount": 1091,
        "earnedPoints": 8
      },
      "version": 1,
      "deliveryDestination": {
        "recipientName": "デモ 太郎",
        "postalCode": "0000000",
        "prefecture": "デモ県",
        "city": "デモ市",
        "addressLine1": "サンプル1",
        "addressLine2": null,
        "phone": "00000000000"
      }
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
