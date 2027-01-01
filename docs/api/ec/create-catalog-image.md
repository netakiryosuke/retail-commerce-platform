# 商品画像登録

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /catalog-images` |
| Audience | `ec-api` |
| 必要権限 | `catalog.write`（対象・actor権限を追加確認） |
| UC | 18 |

## 概要

MIME/実データ/サイズ検証、ランダムID、永続storage。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須 | 同一主体/操作内一意、別入力409 |
| Content-Type | 文字列 | 必須、multipart/form-data | 形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `file` | 文字列 | 必須、binary | 許可画像 jpeg/png/webp 最大5MiB |

許可済み画像のfile part（実データをサイズ/MIME検査）。

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成resource参照：/catalog-images/{imageId} |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | リソースID |
| `mimeType` | 文字列 | 必須、`image/jpeg` / `image/png` / `image/webp` | 画像MIME |
| `sizeBytes` | 整数 | 必須、最小1 | サイズ |
| `state` | 文字列 | 必須、`PENDING` / `READY` / `FAILED` | 保管状態 |
| `createdAt` | 文字列 | 必須、date-time | サーバー確定の不変の画像登録時刻 |
| `publicUrl` | 文字列 / null | 必須 | 公開許可済み配信URLのみ。未公開はnull |

既存の画像管理権限と対象認可を維持し、ストレージ内部キー・sha256や未公開URLは返さない。positionは画像本体ではなく商品/SKUのリンク属性。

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

認可済み管理スタッフの例。

```json
{
  "id": "66666666-6666-4666-8666-666666666666",
  "mimeType": "image/png",
  "sizeBytes": 1024,
  "state": "READY",
  "createdAt": "2026-12-30T09:59:00Z",
  "publicUrl": null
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
