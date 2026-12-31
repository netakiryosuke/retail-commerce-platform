# ポイント手動調整

| 項目 | 内容 |
| --- | --- |
| サブシステム | ポイント基盤（point-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /point-transactions` |
| Audience | `point-admin-api` |
| 必要権限 | `point.admin.adjust` |

## 概要

スタッフ調整権限＋MFA、正規理由/監査、増減0不可。手動調整のみを許可し、イベントや予約の消費/返還を偽装できない。NEW_EARNは正加算のみ、期限延長。CORRECTIONは既存世代の訂正。

閉域API。Method Securityで対象・用途を認可。BFF以外のブラウザ接続はなし。 [ポイント基盤詳細設計](../../POINT_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別検証済みトークン |
| 2 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同じ主体・操作に対して一意。異なる内容は409。 |
| 3 | `Content-Type` | 文字列 | 必須、application/json | リクエスト形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 必須、uuid | 内部会員ID |
| 2 | `delta` | 整数 | 必須、int64、-9007199254740991以上、9007199254740991以下、0不可 | 手動調整値（負値可、0不可） |
| 3 | `kind` | 文字列 | 必須、`NEW_EARN` / `CORRECTION` | 履歴または調整種別 |
| 4 | `reasonCode` | 文字列 | 必須、最小1文字、最大64文字 | 運用理由コード |

#### リクエスト例

```json
{
  "memberId": "22222222-2222-4222-8222-222222222222",
  "delta": 100,
  "kind": "NEW_EARN",
  "reasonCode": "CUSTOMER_CARE"
}
```

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `Location` | 文字列 | 作成リソースURI、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `id` | 文字列 | リソースID、必須、uuid |
| 2 | `memberId` | 文字列 | 内部会員ID、必須、uuid |
| 3 | `kind` | 文字列 | 履歴または調整種別、必須、`RESERVE` / `RELEASE` / `EARN` / `CONSUME` / `RETURN` / `REVOKE` / `EXPIRE` / `ADJUST` / `WITHDRAW_SETTLE` |
| 4 | `balanceDelta` | 整数 | 残高増減、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 5 | `reservedDelta` | 整数 | 予約増減、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 6 | `resultingBalance` | 整数 | 操作後総残高、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 7 | `resultingReserved` | 整数 | 操作後予約合計、必須、int64、0以上、9007199254740991以下 |
| 8 | `occurredAt` | 文字列 | 処理時刻、必須、date-time |
| 9 | `operationRef` | 文字列 | 元業務参照、必須、最小1文字、最大128文字 |
| 10 | `reasonCode` | 文字列 | 運用理由コード、任意、最小1文字、最大64文字 |
| 11 | `actorRef` | 文字列 | 操作者参照（許可スタッフのみ）、任意、最小1文字、最大128文字 |
| 12 | `sequence` | 整数 | 同一操作内の履歴順、必須、int32、1以上。口座全体の因果順序ではない |
| 13 | `epoch` | 整数 / null | 対象期限世代、必須、非null時int64、1以上、9007199254740991以下。該当なしはnull |
| 14 | `availablePrincipalDelta` | 整数 | 利用可能原資Aの増減、必須、int64、-9007199254740991以上、9007199254740991以下 |
| 15 | `realizedDebtDelta` | 整数 | 確定債務Dの増減、必須、int64、-9007199254740991以上、9007199254740991以下 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `201` | 作成 |
| `400` | 構文/形式不正 |
| `401` | 認証不能 |
| `403` | 対象/役割/用途不許可 |
| `404` | 対象なし・開示不可 |
| `409` | 状態・冪等キー競合 |
| `422` | 業務拒否・入力不正 |
| `429` | 制限 |
| `503` | 依存障害・結果不明 |

### 201 Created

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "memberId": "22222222-2222-4222-8222-222222222222",
  "kind": "ADJUST",
  "balanceDelta": 100,
  "reservedDelta": 0,
  "resultingBalance": 1000,
  "resultingReserved": 100,
  "occurredAt": "2026-12-30T10:00:00Z",
  "operationRef": "operation-example",
  "sequence": 1,
  "epoch": 1,
  "availablePrincipalDelta": 100,
  "realizedDebtDelta": 0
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
