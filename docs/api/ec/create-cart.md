# カート作成

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /carts` |
| Audience | `ec-api` |
| 必要権限 | `cart.use`（対象・actor権限を追加確認） |
| UC | 20 |

## 概要

匿名はBFF資格＋カート保護参照、ログイン済みは本人会員。capabilityは匿名作成時応答専用（BFF内で受領・保管）、GETでは返さない。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| Cart-Capability | 文字列 | 条件付き | 匿名BFFのみ必要（claim時は必須）、正規能力証明 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/carts/{cartId} |
| ETag | 文字列 | 対象版の強いETag、子明細更新は親版を照合 |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `state` | 文字列 | 必須、`ACTIVE` / `CLAIMED` / `EXPIRED` | 状態 |
| `items` | CartItem[] | 必須、最小0件、最大100件 |  |
| `version` | 整数 | 必須、最小0 | 状態版 |
| `cartCapability` | 文字列 | 任意 | 匿名作成時のみ返すBFF専用opaque能力証明 |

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
  "state": "ACTIVE",
  "items": [
    {
      "skuId": "22222222-2222-4222-8222-222222222222",
      "quantity": 1,
      "lineVersion": 1
    }
  ],
  "version": 1,
  "cartCapability": "mock-opaque-cart-capability-example"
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
