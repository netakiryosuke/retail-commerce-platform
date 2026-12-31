# ポイント付与ルール照会

| 項目 | 内容 |
| --- | --- |
| サブシステム | ポイント基盤（point-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /point-earn-rules/{ruleId}` |
| Audience | `point-admin-api` |
| 必要権限 | `point.rule.read` |

## 概要

スタッフ専用、版情報とETag。

閉域API。Method Securityで対象・用途を認可。BFF以外のブラウザ接続はなし。 [ポイント基盤詳細設計](../../POINT_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別検証済みトークン |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `ruleId` | 文字列 | 必須、uuid | 対象の内部ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `ETag` | 文字列 | 対象ルール版、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `id` | 文字列 | リソースID、必須、uuid |
| 2 | `versionCode` | 文字列 | 付与ルール不変版、必須、最小1文字、最大64文字 |
| 3 | `revision` | 整数 | 将来版の楽観版、必須、int64、0以上、9007199254740991以下 |
| 4 | `unitYen` | 整数 | 付与単位額（税抜円）、必須、int64、1以上、9007199254740991以下 |
| 5 | `points` | 整数 | ポイント数、必須、int64、0以上、9007199254740991以下 |
| 6 | `effectiveFrom` | 文字列 | 有効開始（含む）、必須、date-time |
| 7 | `effectiveTo` | 文字列 / null | 有効終了（含まない、NULL可）、必須 |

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
  "id": "11111111-1111-4111-8111-111111111111",
  "versionCode": "2026-v1",
  "revision": 1,
  "unitYen": 100,
  "points": 1,
  "effectiveFrom": "2026-12-30T00:00:00Z",
  "effectiveTo": null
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
