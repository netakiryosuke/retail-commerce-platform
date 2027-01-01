# 商品照会

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /ec-products/{productId}` |
| Audience | `ec-api` |
| 必要権限 | `catalog.read`（対象・actor権限を追加確認） |
| UC | 02 |

## 概要

掲載中の対象SKUと参考税込価格・販売可否、管理者は設定値。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `productId` | 文字列 | 必須、uuid | 対象ID |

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
| `masterProductId` | 文字列 | 管理スタッフは必須、顧客/匿名は任意、uuid | 商品マスタID |
| `title` | 文字列 | 必須 | EC名称 |
| `description` | 文字列 | 必須 | EC説明 |
| `representativeSkuId` | 文字列 / null | 必須 |  |
| `categoryIds` | 文字列[] | 必須、最小0件、最大100件 |  |
| `publicImages` | 画像参照[] | 任意 | 公開可のimageId・配信URL |
| `imageIds` | 文字列[] | 必須、最小0件、最大100件 | 認可済み画像ID、position昇順 |
| `imageLinks` | 画像リンク[] | 管理スタッフは必須、0〜100件。顧客/匿名は非返却 | 各imageId（uuid）・position（0〜2147483647、設計候補） |
| `status` | 文字列 | 必須、`DRAFT` / `PUBLISHED` / `SUSPENDED` / `RETIRED` | EC掲載状態 |
| `publishedFrom` | 文字列 / null | 管理スタッフは必須、顧客/匿名は任意 | 公開開始、未設定null |
| `publishedTo` | 文字列 / null | 管理スタッフは必須、顧客/匿名は任意 | 公開終了、未設定null |
| `skus` | EcSku[] | 必須、最小0件、最大100件 | [SKU応答](lookup-ec-sku.md)と同じ認可済み属性 |
| `version` | 整数 | 管理スタッフは必須、顧客/匿名は任意、最小0 | 状態版 |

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
  "id": "11111111-1111-4111-8111-111111111111",
  "masterProductId": "33333333-3333-4333-8333-333333333333",
  "title": "デモ商品",
  "description": "サンプル説明",
  "representativeSkuId": "22222222-2222-4222-8222-222222222222",
  "categoryIds": [
    "44444444-4444-4444-8444-444444444444"
  ],
  "imageIds": [
    "66666666-6666-4666-8666-666666666666",
    "77777777-7777-4777-8777-777777777777",
    "88888888-8888-4888-8888-888888888888"
  ],
  "imageLinks": [
    {
      "imageId": "66666666-6666-4666-8666-666666666666",
      "position": 0
    },
    {
      "imageId": "77777777-7777-4777-8777-777777777777",
      "position": 1
    },
    {
      "imageId": "88888888-8888-4888-8888-888888888888",
      "position": 2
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
      "version": 1,
      "publicImages": [
        {
          "imageId": "66666666-6666-4666-8666-666666666666",
          "url": "https://catalog.example.invalid/images/66666666-6666-4666-8666-666666666666"
        }
      ]
    }
  ],
  "version": 1,
  "publicImages": [
    {
      "imageId": "66666666-6666-4666-8666-666666666666",
      "url": "https://catalog.example.invalid/images/66666666-6666-4666-8666-666666666666"
    },
    {
      "imageId": "88888888-8888-4888-8888-888888888888",
      "url": "https://catalog.example.invalid/images/88888888-8888-4888-8888-888888888888"
    }
  ]
}
```

### 200 正常例（顧客/匿名）

同じ商品でも公開許可済みREADY画像だけを返す例。管理応答でposition 1の素材は公開条件を満たさないため除外される。公開応答にはそのID・URL・位置・件数を含めず、公開可画像だけを保存順で返す。SKUも `imageLinks` を返さない。

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "title": "デモ商品",
  "description": "サンプル説明",
  "representativeSkuId": "22222222-2222-4222-8222-222222222222",
  "categoryIds": [
    "44444444-4444-4444-8444-444444444444"
  ],
  "imageIds": [
    "66666666-6666-4666-8666-666666666666",
    "88888888-8888-4888-8888-888888888888"
  ],
  "status": "PUBLISHED",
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
      "referenceTaxIncludedYen": 1000,
      "available": 8,
      "version": 1,
      "publicImages": [
        {
          "imageId": "66666666-6666-4666-8666-666666666666",
          "url": "https://catalog.example.invalid/images/66666666-6666-4666-8666-666666666666"
        }
      ]
    }
  ],
  "publicImages": [
    {
      "imageId": "66666666-6666-4666-8666-666666666666",
      "url": "https://catalog.example.invalid/images/66666666-6666-4666-8666-666666666666"
    },
    {
      "imageId": "88888888-8888-4888-8888-888888888888",
      "url": "https://catalog.example.invalid/images/88888888-8888-4888-8888-888888888888"
    }
  ]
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
