# 販売SKU追加

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /ec-products/{productId}/skus` |
| Audience | `ec-api` |
| 必要権限 | `catalog.write`（対象・actor権限を追加確認） |
| UC | 05 |

## 概要

マスタSKUの所属と公開状態を確認、EC独自制約。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `productId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `skuId` | 文字列 | 必須、uuid | 共通SKU ID |
| `sellEnabled` | 真偽値 | 必須 | EC販売可 |
| `pointEarnAllowed` | 真偽値 | 必須 | EC付与可 |
| `pointRedeemAllowed` | 真偽値 | 必須 | EC利用可 |
| `imageIds` | 文字列[] | 必須、最小0件、最大100件 |  |

#### リクエスト例

```json
{
  "skuId": "22222222-2222-4222-8222-222222222222",
  "sellEnabled": true,
  "pointEarnAllowed": true,
  "pointRedeemAllowed": true,
  "imageIds": [
    "66666666-6666-4666-8666-666666666666"
  ]
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/ec-products/{productId}/skus/{skuId} |
| ETag | 文字列 | 対象版の強いETag、子明細更新は親版を照合 |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `skuId` | 文字列 | 必須、uuid | 共通SKU ID |
| `sellEnabled` | 真偽値 | 必須 | EC販売可 |
| `pointEarnAllowed` | 真偽値 | 必須 | EC付与可 |
| `pointRedeemAllowed` | 真偽値 | 必須 | EC利用可 |
| `publicImages` | 画像参照[] | 任意 | 公開可のimageId・配信URL |
| `imageIds` | 文字列[] | 必須、最小0件、最大100件 |  |
| `referenceTaxIncludedYen` | 整数 / null | 必須 |  |
| `available` | 整数 / null | 必須 |  |
| `version` | 整数 | 必須、最小0 | 状態版 |

公開商品/SKUのレスポンスは任意フィールド `publicImages`（imageId と公開許可済み配信URLの配列）を含む。未公開画像やストレージ内部キーは返さない。

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 201 | 作成 |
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
  "skuId": "22222222-2222-4222-8222-222222222222",
  "sellEnabled": true,
  "pointEarnAllowed": true,
  "pointRedeemAllowed": true,
  "imageIds": [
    "66666666-6666-4666-8666-666666666666"
  ],
  "referenceTaxIncludedYen": 1000,
  "available": 8,
  "version": 1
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
