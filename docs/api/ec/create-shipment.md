# 出荷確定操作

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /shipments` |
| Audience | `ec-api` |
| 必要権限 | `order.ship`（対象・actor権限を追加確認） |
| UC | 48 |

## 概要

固定顧客総額、税・capture/在庫確保、Outbox一括。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| If-Match | 文字列 | 必須 | 対象の強いETag（作成された子取引では親Checkout/Order版） |
| Verified-Case-Ref | 文字列 | 条件付き | 退会済み/例外窓口の本人確認済みケース |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `orderId` | 文字列 | 必須、uuid | 出荷対象注文ID |

#### リクエスト例

```json
{
  "orderId": "77777777-7777-4777-8777-777777777777"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/shipments/{shipmentId} |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `orderId` | 文字列 | 必須、uuid | 注文ID |
| `state` | 文字列 | 必須、`PENDING` / `CONFIRMED` / `PAYMENT_ATTENTION` | 出荷取引状態 |
| `shippedAt` | 文字列 / null | 必須 |  |
| `amounts` | オブジェクト | 必須 | 固定金額と見積/確定税・付与 |
| `operationalDate` | 文字列 / null | 必須、date | 確定業務日（未確定null、取引の記録値） |
| `version` | 整数 | 必須、0〜9007199254740991 | 出荷取引状態版 |
| `lines` | ShipmentLine[] | 必須、0〜101件 | CONFIRMED前は空配列。確定時の商品明細全部と送料明細（最大1件） |
| `lines[].lineId` | 文字列 | 必須、uuid | 確定出荷明細ID（注文明細IDと別） |
| `lines[].sourceOrderLineId` | 文字列 / null | 必須、uuidまたはnull | PRODUCTの元注文明細ID、SHIPPINGはnull |
| `lines[].lineType` | 文字列 | 必須、PRODUCT / SHIPPING | 商品・送料区分 |
| `lines[].skuId`, `commonCategoryId` | 文字列 / null | 必須、PRODUCTはuuid、SHIPPINGはnull | 固定SKU・共通分類正本ID |
| `lines[].skuName`, `categoryName` | 文字列 / null | 必須、PRODUCTは1〜200字、SHIPPINGはnull | 固定商品・分類名称 |
| `lines[].quantity` | 整数 | 必須、1〜9007199254740991 | 確定数量、送料は1 |
| `lines[].grossAmount`, `pointDiscountAmount`, `chargeAmount`, `taxAmount`, `netAmount` | 整数 | 必須、0〜9007199254740991 | 確定値引前税込・ポイント値引・値引後税込・税・税抜円 |
| `lines[].taxRateBps` | 整数 | 必須、0〜10000 | 確定適用税率bps |
| `lines[].usedPoints`, `earnedPoints` | 整数 | 必須、0〜9007199254740991 | 固定使用・付与pt配賦、送料は0 |
| `lines[].earnRuleVersion` | 文字列 / null | 必須、PRODUCTは1〜200字、SHIPPINGで版なしはnull | 採用付与ルール版 |

出荷確定前は未成立の明細・税・ポイント配賦を成功確定値として生成しない（`lines=[]`、`shippedAt/operationalDate=null`）。従来の `amounts` は見積/確定の区別を状態で保持する。確定時は全明細の `chargeAmount= grossAmount-pointDiscountAmount = netAmount+taxAmount`、PRODUCTのgross合計が伝票grossAmount、SHIPPINGのgrossがshippingAmount、税・値引・請求・税抜・付与の合計は伝票amountsと一致。送料は値引/pt対象外。元取引の固定金額を応答整形で再計算しない。対象権限確認後の出荷業務属性だけを返し、PSP capture ID、在庫側処理ID、操作者・ケース参照、配送PII、処理権は含めない。通常表示の取捨選択はBFF。

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 201 | 作成 |
| 202 | 操作受付・結果確認中 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし・開示不可 |
| 409 | 状態・不足・冪等競合 |
| 412 | 版の不一致 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 201 正常例

```json
{
  "id": "88888888-8888-4888-8888-888888888888",
  "orderId": "77777777-7777-4777-8777-777777777777",
  "state": "CONFIRMED",
  "shippedAt": "2026-12-30T10:00:00Z",
  "amounts": {
    "grossAmount": 1000,
    "pointDiscountAmount": 100,
    "shippingAmount": 300,
    "chargeAmount": 1200,
    "taxAmount": 109,
    "netAmount": 1091,
    "earnedPoints": 8
  },
  "operationalDate": "2026-12-30",
  "version": 2,
  "lines": [
    {
      "lineId": "018f0000-0000-7000-8000-000000000006",
      "sourceOrderLineId": "018f0000-0000-7000-8000-000000000003",
      "lineType": "PRODUCT",
      "skuId": "66666666-6666-4666-8666-666666666666",
      "commonCategoryId": "77777777-7777-4777-8777-777777777777",
      "skuName": "試験商品",
      "categoryName": "共通分類",
      "quantity": 1,
      "grossAmount": 1000,
      "pointDiscountAmount": 100,
      "chargeAmount": 900,
      "taxAmount": 82,
      "netAmount": 818,
      "taxRateBps": 1000,
      "usedPoints": 100,
      "earnedPoints": 8,
      "earnRuleVersion": "rule-v1"
    },
    {
      "lineId": "018f0000-0000-7000-8000-000000000007",
      "sourceOrderLineId": null,
      "lineType": "SHIPPING",
      "skuId": null,
      "commonCategoryId": null,
      "skuName": null,
      "categoryName": null,
      "quantity": 1,
      "grossAmount": 300,
      "pointDiscountAmount": 0,
      "chargeAmount": 300,
      "taxAmount": 27,
      "netAmount": 273,
      "taxRateBps": 1000,
      "usedPoints": 0,
      "earnedPoints": 0,
      "earnRuleVersion": null
    }
  ]
}
```

### 202 確認中例

```json
{
  "id": "88888888-8888-4888-8888-888888888888",
  "orderId": "77777777-7777-4777-8777-777777777777",
  "state": "PENDING",
  "shippedAt": null,
  "amounts": {
    "grossAmount": 1000,
    "pointDiscountAmount": 100,
    "shippingAmount": 300,
    "chargeAmount": 1200,
    "taxAmount": 109,
    "netAmount": 1091,
    "earnedPoints": 8
  },
  "operationalDate": null,
  "version": 0,
  "lines": []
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
