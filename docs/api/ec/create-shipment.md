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
| `state` | 文字列 | 必須、`PENDING` / `CAPTURED` / `CONFIRMED` / `PAYMENT_ATTENTION` | 出荷取引状態 |
| `shippedAt` | 文字列 / null | 必須 |  |
| `amounts` | オブジェクト | 必須 |  |
| `operationalDate` | 文字列 / null | 必須、date | 確定出荷業務日。未確定null |
| `version` | 整数 | 必須、0〜9007199254740991 | 出荷自身の版 |
| `lines` | ShipmentLine[] | 必須、0〜101件 | 確定出荷明細。未確定は空配列 |

ShipmentLineの各項目（全項目必須、整数は0〜9007199254740991。ただしquantityは1以上、taxRateBpsは0〜10000）。

| 項目名 | 型 | 説明 |
|---|---|---|
| `lineId` | uuid | 出荷自身の明細ID |
| `sourceOrderLineId` | uuid / null | 元注文明細ID、送料はnull |
| `lineType` | 文字列 | PRODUCT / SHIPPING |
| `skuId`, `commonCategoryId` | uuid / null | 確定商品・分類ID。送料はnull |
| `skuName`, `categoryName` | 文字列 / null | 確定snapshot（各1〜200文字）、送料はnull |
| `quantity` | 整数 | 確定数量（送料は1） |
| `grossAmount`, `pointDiscountAmount`, `chargeAmount` | 整数 | 固定税込額・値引・請求額 |
| `taxAmount`, `netAmount`, `taxRateBps` | 整数 | 確定税額・税抜額・税率 |
| `usedPoints`, `earnedPoints` | 整数 | 固定使用/付与pt、送料は0 |
| `earnRuleVersion` | 文字列 / null | 暫定schema。保存済み採用版（1〜200文字）、送料の非適用値/null許容は未承認、実装前に決定 |

確定前のshippedAt/operationalDateはnull、linesは空配列。CAPTUREDとCONFIRMEDを区別し、既存amountsは税込商品総額・送料別の意味を維持する。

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

### 201 正常例（送料無料適用）

```json
{
  "id": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
  "orderId": "77777777-7777-4777-8777-777777777777",
  "state": "PENDING",
  "shippedAt": null,
  "amounts": {
    "grossAmount": 1000,
    "pointDiscountAmount": 100,
    "shippingAmount": 0,
    "chargeAmount": 900,
    "taxAmount": 81,
    "netAmount": 819,
    "earnedPoints": 8
  },
  "operationalDate": null,
  "version": 0,
  "lines": []
}
```

### 202 正常例（決済済み・出荷未確定）

```json
{
  "id": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
  "orderId": "77777777-7777-4777-8777-777777777777",
  "state": "CAPTURED",
  "shippedAt": null,
  "amounts": {
    "grossAmount": 1000,
    "pointDiscountAmount": 100,
    "shippingAmount": 0,
    "chargeAmount": 900,
    "taxAmount": 81,
    "netAmount": 819,
    "earnedPoints": 8
  },
  "operationalDate": null,
  "version": 1,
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
