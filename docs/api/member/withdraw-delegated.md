# 本人確認済依頼の代理退会

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /admin/members/{ref}/withdrawals` |
| Audience | `member-admin-api` |
| 必要権限 | `member.admin.delegated-withdraw` |

## 概要

本人確認済みの窓口案件に基づき、権限を持つスタッフが代理退会を開始します。通常の退会制約を迂回しません。

閉域API。ブラウザから直接呼び出さない。認証認可・処理責務・トランザクションは [会員詳細設計](../../MEMBER_API_ERD_USECASES.md) を参照。

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer <access token> | 用途別の検証済みOAuth2アクセストークン |
| 2 | `If-Match` | 文字列 | 必須、`^"[0-9]+"$` | 直前に取得した強いETag（会員版） |
| 3 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同一主体・操作に対して一意。同じpayloadのみ再送可 |
| 4 | `Content-Type` | 文字列 | 必須、application/json | JSONリクエスト |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `ref` | 文字列 | 必須、uuid | 事務処理用の会員参照ID |

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `caseRef` | 文字列 | 必須、最小1文字、最大100文字 | 本人確認済み窓口案件の識別子 |
| 2 | `reasonCode` | 文字列 | 必須、最小1文字、最大64文字 | 安全な業務理由コード |

#### リクエスト例

```json
{
  "caseRef": "CASE-000123",
  "reasonCode": "MEMBER_REQUEST"
}
```

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

#### 202

| | 項目名 | 型 | 説明（書式） |
| --- | --- | --- | --- |
| 1 | `requestId` | 文字列 | 退会受付番号、uuid、必須 |
| 2 | `status` | 文字列 | 会員または退会依頼の状態、`DRAFT` / `PREPARING` / `ABORTING` / `REJECTED` / `COMMITTED`、必須 |
| 3 | `reasonCode` | 文字列 | 安全な業務理由コード、最小1文字、最大64文字、任意 |
| 4 | `updatedAt` | 文字列 | 状態更新日時、date-time、必須 |

#### 204

なし

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `202` | 調整中 |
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
  "requestId": "44444444-4444-4444-8444-444444444444",
  "status": "PREPARING",
  "updatedAt": "2026-12-30T10:00:00Z"
}
```

### 204 No Content

レスポンスボディなし。

### 404 Not Found（エラー例）

```json
{
  "code": "NOT_FOUND",
  "correlationId": "request-example-001"
}
```

エラーコードの名称は設計候補。実レスポンスはOpenAPIと共通エラー契約に整合させる。

[OpenAPI定義書](../member.openapi.json) ／ [会員API一覧](README.md)
