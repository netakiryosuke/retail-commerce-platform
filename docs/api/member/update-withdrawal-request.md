# 退会依頼確定

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /members/{memberId}/withdrawal-requests/{requestId}` |
| Audience | `member-api` / `member-admin-api` |
| 必要権限 | `member.withdraw（顧客） OR member.admin.delegated-withdraw（従業員）` |

## 概要

DRAFTの退会意思を確定しPREPARINGへ遷移させる唯一の操作。本人は直近再認証、従業員はMFAと登録済案件との照合。If-Matchは退会依頼自身の版、DRAFTに固定した対象会員版もロック下で照合する。会員版相違は409、依頼版相違は412。同一キーで再送可。他状態への任意更新不可。

閉域API。顧客/スタッフ/機械の役割・対象・用途はApplicationServiceで検証する。ブラウザから直接呼び出さない。Domainの返却値をControllerでAPIの表現へ変換する。 [会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別の検証済みOAuth2アクセストークン |
| 2 | `If-Match` | 文字列 | 必須、`^"[0-9]+"$` | 更新する対象リソースの直前の強いETag。 |
| 3 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同一主体・操作に対して一意。同じpayloadのみ再送可 |
| 4 | `Content-Type` | 文字列 | 必須、application/json | JSONリクエスト |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 必須、uuid | 会員基盤の内部ID。顧客ブラウザに露出しない。本人/スタッフの対象認可が必須。 |
| 2 | `requestId` | 文字列 | 必須、uuid | 退会依頼ID |

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `status` | 文字列 | 必須、`PREPARING` | 会員または退会依頼の状態 |

#### リクエスト例

```json
{
  "status": "PREPARING"
}
```

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `Location` | 文字列 | 作成/受付したリソースURI、必須 |
| 2 | `ETag` | 文字列 | 対象リソースの版を表す強いETag、必須 |

### 正常系 ResponseBody

#### 202

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `requestId` | 文字列 | 退会依頼ID、必須、uuid |
| 2 | `status` | 文字列 | 会員または退会依頼の状態、必須、`DRAFT` / `PREPARING` / `ABORTING` / `REJECTED` / `COMMITTED` |
| 3 | `reasonCode` | 文字列 | 理由コード、任意、最小1文字、最大64文字 |
| 4 | `updatedAt` | 文字列 | 更新日時、必須、date-time |
| 5 | `version` | 整数 | リソースの版、必須、int64、0以上 |

#### 204

なし

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `202` | 退会調整中 |
| `204` | 退会成立 |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `409` | 状態・冪等キー競合または未完了取引 |
| `412` | 版不一致 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 202 Accepted

```json
{
  "requestId": "33333333-3333-4333-8333-333333333333",
  "status": "PREPARING",
  "updatedAt": "2026-12-30T10:00:00Z",
  "version": 1
}
```

### 204 No Content

レスポンスボディなし。

### 403 Forbidden（エラー例）

```json
{
  "code": "FORBIDDEN",
  "correlationId": "request-example-001"
}
```

エラーコード名は設計候補。入力PIIや生トークンは返さない。

[OpenAPI定義書](../member.openapi.json) ／ [会員API一覧](README.md)
