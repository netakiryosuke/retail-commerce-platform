# ポイント残高照会

| 項目 | 内容 |
| --- | --- |
| サブシステム | ポイント基盤（point-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /point-accounts/{memberId}` |
| Audience | `point-api` / `point-admin-api` / `point-internal` |
| 必要権限 | `point.read OR point.admin.read OR ec.point.read` |

## 概要

顧客本人・会員管理従業員・許可EC M2M。現在の会員資格とJST業務日の期限を、サーバーが一度確定した評価時刻で評価する。仮会員・非ACTIVE口座のavailableは0。依存・評価不能は503であり0で代替しない。GETは失効を記録する業務変更をしない。口座の保存値と評価値を区別し、期限切れの最終有効期限も保持する。予約個別明細・内部キーは返さない。

閉域API。Method Securityで対象・用途を認可。BFF以外のブラウザ接続はなし。 [ポイント基盤詳細設計](../../POINT_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別検証済みトークン |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 必須、uuid | 対象の内部ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 内部会員ID、必須、uuid |
| 2 | `balance` | 整数 | 総残高（負値可）、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 3 | `reserved` | 整数 | 予約合計、必須、int64、0以上、9007199254740991以下 |
| 4 | `available` | 整数 | evaluatedAtで評価した利用可能ポイント（非負）、必須、int64、0以上、9007199254740991以下 |
| 5 | `validThrough` | 文字列 / null | 現在世代の最終有効期限（JST業務日、期限切れ/閉鎖後も保持、未付与のみnull）、必須 |
| 6 | `state` | 文字列 | 口座状態、必須、`ACTIVE` / `PREPARED` / `CLOSED` |
| 7 | `version` | 整数 | リソース版、必須、int64、0以上、9007199254740991以下 |

| 8 | `availablePrincipal` | 整数 | 保存時点の未予約原資A（未記録失効を差し引かない）、必須、int64、0以上、9007199254740991以下 |
| 9 | `realizedDebt` | 整数 | 保存済み確定債務D、必須、int64、0以上、9007199254740991以下 |
| 10 | `currentEpoch` | 整数 / null | 現在世代（未付与null）、必須、int64、1以上、9007199254740991以下 |
| 11 | `evaluatedAt` | 文字列 | サーバー評価時刻、必須、date-time |
| 12 | `validityPeriods` | 配列 | 全期限世代（世代順）、必須。未付与は空配列 |

`validityPeriods` の各要素（全項目必須）：

| 項目名 | 型 | 説明 |
| --- | --- | --- |
| `epoch` | 整数 | 世代番号、int64、1以上、9007199254740991以下 |
| `openedAt` | 文字列 | 最初の確定EARN時刻、date-time |
| `lastEarnedOn` | 文字列 | 最終獲得JST業務日、date |
| `validThrough` | 文字列 | 最終有効JST業務日、date |
| `closedAt` | 文字列 / null | 実閉鎖記録時刻、date-time。未記録なら期限経過後もnull |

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
| `503` | 依存障害・結果不明（資格取得/口座評価不能を0で代替しない） |

### 200 OK

```json
{
  "memberId": "22222222-2222-4222-8222-222222222222",
  "balance": 1000,
  "reserved": 100,
  "available": 900,
  "validThrough": "2027-12-30",
  "state": "ACTIVE",
  "version": 2,
  "availablePrincipal": 900,
  "realizedDebt": 0,
  "currentEpoch": 1,
  "evaluatedAt": "2027-01-01T00:00:00Z",
  "validityPeriods": [
    {
      "epoch": 1,
      "openedAt": "2026-12-30T01:00:00Z",
      "lastEarnedOn": "2026-12-30",
      "validThrough": "2027-12-30",
      "closedAt": null
    }
  ]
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
