# 商品更新

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /ec-products/{productId}` |
| Audience | `ec-api` |
| 必要権限 | `catalog.write`（対象・actor権限を追加確認） |
| UC | 04 |

## 概要

掲載・説明・代表SKU・カテゴリ・画像を許可属性のみ更新。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| If-Match | 文字列 | 必須 | 対象の強いETag（作成された子取引では親Checkout/Order版） |
| Content-Type | 文字列 | 必須、application/merge-patch+json | 形式 |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `productId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `title` | 文字列 | 任意 | EC名称 |
| `description` | 文字列 | 任意 | EC説明 |
| `representativeSkuId` | 文字列 / null | 任意 |  |
| `categoryIds` | 文字列[] | 任意、最小0件、最大100件 |  |
| `imageIds` | 文字列[] | 任意、最小0件、最大100件 |  |
| `status` | 文字列 | 任意、`DRAFT` / `PUBLISHED` / `SUSPENDED` / `RETIRED` | EC掲載状態 |
| `publishedFrom` | 文字列 / null | 任意 |  |
| `publishedTo` | 文字列 / null | 任意 |  |

#### リクエスト例

```json
{
  "status": "PUBLISHED",
  "representativeSkuId": "22222222-2222-4222-8222-222222222222"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| ETag | 文字列 | 対象版の強いETag、子明細更新は親版を照合 |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `masterProductId` | 文字列 | 任意、uuid | 商品マスタID |
| `title` | 文字列 | 必須 | EC名称 |
| `description` | 文字列 | 必須 | EC説明 |
| `representativeSkuId` | 文字列 / null | 必須 |  |
| `categoryIds` | 文字列[] | 必須、最小0件、最大100件 |  |
| `publicImages` | 画像参照[] | 任意 | 公開可のimageId・配信URL |
| `imageIds` | 文字列[] | 必須、最小0件、最大100件 |  |
| `status` | 文字列 | 必須、`DRAFT` / `PUBLISHED` / `SUSPENDED` / `RETIRED` | EC掲載状態 |
| `publishedFrom` | 文字列 / null | 任意 |  |
| `publishedTo` | 文字列 / null | 任意 |  |
| `skus` | EcSku[] | 必須、最小0件、最大100件 |  |
| `version` | 整数 | 任意、最小0 | 状態版 |

公開商品/SKUのレスポンスは任意フィールド `publicImages`（imageId と公開許可済み配信URLの配列）を含む。未公開画像やストレージ内部キーは返さない。

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 200 | 成功 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし・開示不可 |
| 409 | 状態・不足・冪等競合 |
| 412 | 版の不一致 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "masterProductId": "33333333-3333-4333-8333-333333333333",
  "title": "デモ商品",
  "description": "サンプル説明",
  "representativeSkuId": "22222222-2222-4222-8222-222222222222",
  "categoryIds": [
    "44444444-4444-4444-8444-444444444444"
  ],
  "imageIds": [
    "66666666-6666-4666-8666-666666666666"
  ],
  "status": "PUBLISHED",
  "publishedFrom": "2026-12-30T10:00:00Z",
  "publishedTo": null,
  "skus": [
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
  ],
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
