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

顧客本人・会員管理従業員・許可EC M2M。資格と現在期限を評価する。仮会員available=0、負残高はavailableには含めない。GETは失効を記録する業務変更をしない。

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
| 4 | `available` | 整数 | 利用可能ポイント（非負）、必須、int64、0以上、9007199254740991以下 |
| 5 | `validThrough` | 文字列 / null | 有効期限（JST業務日）、必須 |
| 6 | `state` | 文字列 | 口座状態、必須、`ACTIVE` / `PREPARED` / `CLOSED` |
| 7 | `version` | 整数 | リソース版、必須、int64、0以上、9007199254740991以下 |
| 8 | `availablePrincipal` | 整数 | 記録済み利用可能原資A、必須、int64、0以上、9007199254740991以下。資格・現在期限評価後のavailableとは区別する。 |
| 9 | `realizedDebt` | 整数 | 確定債務D、必須、int64、0以上、9007199254740991以下 |
| 10 | `currentEpoch` | 整数 / null | 現在の期限世代、必須、非null時int64、1以上、9007199254740991以下。未付与時null |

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
  "memberId": "22222222-2222-4222-8222-222222222222",
  "balance": 1000,
  "reserved": 100,
  "available": 900,
  "validThrough": "2027-12-30",
  "state": "ACTIVE",
  "version": 1,
  "availablePrincipal": 900,
  "realizedDebt": 0,
  "currentEpoch": 1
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
