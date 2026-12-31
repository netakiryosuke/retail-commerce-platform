# 商品登録

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /ec-products` |
| Audience | `ec-api` |
| 必要権限 | `catalog.write`（対象・actor権限を追加確認） |
| UC | 03 |

## 概要

マスタProduct存在を公開レプリカから照合。DRAFT作成。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `masterProductId` | 文字列 | 必須、uuid | 商品マスタID |
| `title` | 文字列 | 必須 | EC名称 |
| `description` | 文字列 | 必須 | EC説明 |
| `categoryIds` | 文字列[] | 必須、最小0件、最大100件 |  |
| `imageIds` | 文字列[] | 必須、最小0件、最大100件 |  |

#### リクエスト例

```json
{
  "masterProductId": "33333333-3333-4333-8333-333333333333",
  "title": "デモ商品",
  "description": "サンプル説明",
  "categoryIds": [
    "44444444-4444-4444-8444-444444444444"
  ],
  "imageIds": [
    "66666666-6666-4666-8666-666666666666"
  ]
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/ec-products/{productId} |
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
  "id": "11111111-1111-4111-8111-111111111111",
  "masterProductId": "33333333-3333-4333-8333-333333333333",
  "title": "デモ商品",
  "description": "サンプル説明",
  "representativeSkuId": null,
  "categoryIds": [
    "44444444-4444-4444-8444-444444444444"
  ],
  "imageIds": [
    "66666666-6666-4666-8666-666666666666"
  ],
  "status": "DRAFT",
  "publishedFrom": null,
  "publishedTo": null,
  "skus": [],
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
