# 商品画像照会

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /catalog-images/{imageId}` |
| Audience | `ec-api` |
| 必要権限 | `catalog.read`（対象・actor権限を追加確認） |
| UC | 19 |

## 概要

画像管理と登録結果、未公開画像非公開。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `imageId` | 文字列 | 必須、uuid | 対象ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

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
