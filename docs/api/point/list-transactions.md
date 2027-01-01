# ポイント履歴検索

| 項目 | 内容 |
| --- | --- |
| サブシステム | ポイント基盤（point-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /point-transactions` |
| Audience | `point-api` / `point-admin-api` |
| 必要権限 | `point.read OR point.admin.read` |

## 概要

対象会員の履歴検索。本人/権限あるスタッフのみ。操作者/理由の監査情報は権限のない応答から除く。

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
| 1 | `memberId` | 文字列 | 必須、uuid | 対象会員ID |
| 2 | `from` | 文字列 | 任意、date-time | 開始時刻（含む） |
| 3 | `to` | 文字列 | 任意、date-time | 終了時刻（含まない） |
| 4 | `kind` | 文字列 | 任意、`RESERVE` / `RELEASE` / `EARN` / `CONSUME` / `RETURN` / `REVOKE` / `EXPIRE` / `ADJUST` / `WITHDRAW_SETTLE` | 履歴種別 |
| 5 | `page` | 整数 | 任意、0以上、省略時 0 | 0始まりページ |
| 6 | `size` | 整数 | 任意、1以上、100以下、省略時 20 | ページサイズ最大100 |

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
| 3 | `content[].memberId` | 文字列 | 内部会員ID、必須、uuid |
| 4 | `content[].kind` | 文字列 | 履歴または調整種別、必須、`RESERVE` / `RELEASE` / `EARN` / `CONSUME` / `RETURN` / `REVOKE` / `EXPIRE` / `ADJUST` / `WITHDRAW_SETTLE` |
| 5 | `content[].balanceDelta` | 整数 | 残高増減、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 6 | `content[].reservedDelta` | 整数 | 予約増減、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 7 | `content[].availablePrincipalDelta` | 整数 | 未予約原資Aの増減、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 8 | `content[].realizedDebtDelta` | 整数 | 確定債務Dの増減、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 9 | `content[].resultingBalance` | 整数 | 操作後総残高、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 10 | `content[].resultingReserved` | 整数 | 操作後予約合計、必須、int64、0以上、9007199254740991以下 |
| 11 | `content[].epoch` | 整数 / null | 該当期限世代、必須、非null時int64、1以上、9007199254740991以下、世代なしはnull |
| 12 | `content[].occurredAt` | 文字列 | 処理時刻、必須、date-time |
| 13 | `content[].operationRef` | 文字列 | 同じ業務操作の不透明外部参照（sequence=1の履歴ID、PO確認待ち）、必須、標準uuid（小文字ハイフン付き36字） |
| 14 | `content[].sequence` | 整数 | 同一業務操作内の順番（注文イベントsequenceとは別）、必須、int32、1以上、2147483647以下 |
| 15 | `content[].reasonCode` | 文字列 | 運用理由コード（監査情報の開示権限を持つスタッフのみ必要時）、任意、最小1文字、最大64文字 |
| 16 | `content[].actorRef` | 文字列 | 不透明な操作者参照（監査情報の開示権限を持つスタッフのみ必要時）、任意、最小1文字、最大128文字 |
| 17 | `page` | 整数 | 0始まりのページ番号、必須、0以上 |
| 18 | `size` | 整数 | ページサイズ、必須、1以上、100以下 |
| 19 | `totalElements` | 整数 | 総件数、必須、int64、0以上、9007199254740991以下 |
| 20 | `totalPages` | 整数 | 総ページ数、必須、int64、0以上、9007199254740991以下 |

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
      "id": "11111111-1111-7111-8111-111111111111",
      "memberId": "22222222-2222-4222-8222-222222222222",
      "kind": "EARN",
      "balanceDelta": 100,
      "reservedDelta": 0,
      "availablePrincipalDelta": 100,
      "realizedDebtDelta": 0,
      "resultingBalance": 1000,
      "resultingReserved": 100,
      "epoch": 1,
      "occurredAt": "2026-12-30T10:00:00Z",
      "operationRef": "11111111-1111-7111-8111-111111111111",
      "sequence": 1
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
