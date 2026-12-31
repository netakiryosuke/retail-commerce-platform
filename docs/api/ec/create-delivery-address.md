# 配送先登録

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /delivery-addresses` |
| Audience | `ec-api` |
| 必要権限 | `customer.address`（対象・actor権限を追加確認） |
| UC | 29 |

## 概要

本人のEC保存住所。退会受付との排他。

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
| `recipientName` | 文字列 | 必須 | 宛名 |
| `postalCode` | 文字列 | 必須 | 郵便番号 |
| `prefecture` | 文字列 | 必須 | 都道府県 |
| `city` | 文字列 | 必須 | 市区町村 |
| `addressLine1` | 文字列 | 必須 | 町名番地 |
| `addressLine2` | 文字列 / null | 必須 |  |
| `phone` | 文字列 | 必須 | 配送連絡先 |

#### リクエスト例

```json
{
  "recipientName": "デモ 太郎",
  "postalCode": "0000000",
  "prefecture": "デモ県",
  "city": "デモ市",
  "addressLine1": "サンプル1",
  "addressLine2": null,
  "phone": "00000000000"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/delivery-addresses/{addressId} |
| ETag | 文字列 | 対象版の強いETag、子明細更新は親版を照合 |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `recipientName` | 文字列 | 必須 | 宛名 |
| `postalCode` | 文字列 | 必須 | 郵便番号 |
| `prefecture` | 文字列 | 必須 | 都道府県 |
| `city` | 文字列 | 必須 | 市区町村 |
| `addressLine1` | 文字列 | 必須 | 町名番地 |
| `addressLine2` | 文字列 / null | 必須 |  |
| `phone` | 文字列 | 必須 | 配送連絡先 |
| `version` | 整数 | 必須、最小0 | 状態版 |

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
  "id": "66666666-6666-4666-8666-666666666666",
  "recipientName": "デモ 太郎",
  "postalCode": "0000000",
  "prefecture": "デモ県",
  "city": "デモ市",
  "addressLine1": "サンプル1",
  "addressLine2": null,
  "phone": "00000000000",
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
