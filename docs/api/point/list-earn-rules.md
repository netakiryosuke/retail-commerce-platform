# ポイント付与ルール検索

| 項目 | 内容 |
| --- | --- |
| サブシステム | ポイント基盤（point-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /point-earn-rules` |
| Audience | `point-admin-api` / `point-internal` |
| 必要権限 | `point.rule.read OR ec.point.rule.read` |

## 概要

スタッフ通常検索。EC M2MはeffectiveAt必須、この時点の採用版1件、欠損404。

閉域API。Method Securityで対象・用途を認可。BFF以外のブラウザ接続はなし。 [ポイント基盤詳細設計](../../POINT_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別検証済みトークン |

### PathParameters

なし

### QueryParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `effectiveAt` | 文字列 | 任意、date-time | 適用時点（EC必須） |
| 2 | `page` | 整数 | 任意、0以上、省略時 0 | 0始まりページ |
| 3 | `size` | 整数 | 任意、1以上、100以下、省略時 20 | ページサイズ最大100 |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `content` | 配列<オブジェクト> | ページ内一覧、必須、最大100件 |
| 2 | `content[].id` | 文字列 | リソースID、必須、uuid |
| 3 | `content[].versionCode` | 文字列 | 付与ルール不変版、必須、最小1文字、最大64文字 |
| 4 | `content[].revision` | 整数 | 将来版の楽観版、必須、int64、0以上、9007199254740991以下 |
| 5 | `content[].unitYen` | 整数 | 付与単位額（税抜円）、必須、int64、1以上、9007199254740991以下 |
| 6 | `content[].points` | 整数 | ポイント数、必須、int64、0以上、9007199254740991以下 |
| 7 | `content[].effectiveFrom` | 文字列 | 有効開始（含む）、必須、date-time |
| 8 | `content[].effectiveTo` | 文字列 / null | 有効終了（含まない、NULL可）、必須 |
| 9 | `page` | 整数 | 0始まりのページ番号、必須、0以上 |
| 10 | `size` | 整数 | ページサイズ、必須、1以上、100以下 |
| 11 | `totalElements` | 整数 | 総件数、必須、int64、0以上、9007199254740991以下 |
| 12 | `totalPages` | 整数 | 総ページ数、必須、int64、0以上、9007199254740991以下 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 成功 |
| `400` | 構文/形式不正 |
| `401` | 認証不能 |
| `403` | 対象/役割/用途不許可 |
| `404` | 対象なし・開示不可 |
| `422` | 業務拒否・入力不正 |
| `429` | 制限 |
| `503` | 依存障害・結果不明 |

### 200 OK

```json
{
  "content": [
    {
      "id": "11111111-1111-4111-8111-111111111111",
      "versionCode": "2026-v1",
      "revision": 1,
      "unitYen": 100,
      "points": 1,
      "effectiveFrom": "2026-12-30T00:00:00Z",
      "effectiveTo": null
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

### 403 Forbidden（エラー例）

Content-Type: `application/problem+json`（[共通エラー契約](../PROBLEM_DETAILS.md)）

```json
{
  "type": "about:blank",
  "title": "Forbidden",
  "status": 403,
  "detail": "The requested operation is not permitted.",
  "instance": "urn:uuid:18bdaab1-e51a-4e4a-b1d0-95a3004a7b7e",
  "code": "FORBIDDEN",
  "correlationId": "request-example-001"
}
```

エラーに生token/PIIを含めない。エラーコード名は設計候補。

[OpenAPI定義書](../point.openapi.json) ／ [ポイントAPI一覧](README.md)
