# 商品検索

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /ec-products` |
| Audience | `ec-api` |
| 必要権限 | `catalog.read`（対象・actor権限を追加確認） |
| UC | 01 |

## 概要

顧客/匿名は公開・有効な商品だけ。スタッフは非公開を含む対象範囲。価格参考表示含む。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

なし

### QueryParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `categoryId` | 文字列 | 任意、uuid | EC販促カテゴリID |
| `name` | 文字列 | 任意 | 商品名部分一致 |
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
| `content` | EcProduct[] | 必須、最小0件、最大100件 | [商品照会応答](lookup-ec-product.md)と同じ認可済み属性 |
| `number` | 整数 | 必須、最小0 | ページ番号 |
| `size` | 整数 | 必須、最小1 | ページサイズ |
| `totalElements` | 整数 | 必須、最小0 | 全件数 |
| `totalPages` | 整数 | 必須、最小0 | 総ページ数 |

管理権限のある対象のスタッフ応答では `imageLinks`（imageId・保存position）を必須とし、既存imageIdsと同じリンクをposition昇順で返す。公開商品/SKUでは顧客/匿名にimageLinksや未公開画像のID・位置・URLを返さず、imageIds/publicImagesは公開許可済みREADY画像だけをposition昇順で返す。公開不可の配信URL・ストレージ内部キー・ハッシュは返さない。`EcSku` には所属 `ecProductId` と独立した `state`（候補ACTIVE/RETIRED）を含み、公開応答はACTIVEに限る。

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

認可済み管理スタッフの例。

```json
{
  "content": [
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
      "imageLinks": [
        {
          "imageId": "66666666-6666-4666-8666-666666666666",
          "position": 0
        }
      ],
      "status": "PUBLISHED",
      "publishedFrom": "2026-12-30T10:00:00Z",
      "publishedTo": null,
      "skus": [
        {
          "skuId": "22222222-2222-4222-8222-222222222222",
          "ecProductId": "11111111-1111-4111-8111-111111111111",
          "state": "ACTIVE",
          "sellEnabled": true,
          "pointEarnAllowed": true,
          "pointRedeemAllowed": true,
          "imageIds": [
            "66666666-6666-4666-8666-666666666666"
          ],
          "imageLinks": [
            {
              "imageId": "66666666-6666-4666-8666-666666666666",
              "position": 0
            }
          ],
          "referenceTaxIncludedYen": 1000,
          "available": 8,
          "version": 1
        }
      ],
      "version": 1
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
