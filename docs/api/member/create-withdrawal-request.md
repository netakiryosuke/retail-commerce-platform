# 退会依頼作成

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /members/{memberId}/withdrawal-requests` |
| Audience | `member-api` / `member-admin-api` |
| 必要権限 | `member.withdraw（顧客） OR member.admin.delegated-withdraw（従業員）` |

## 概要

顧客本人は対象会員版を指定、スタッフはさらに本人確認済み案件・理由必須（MFA）。DRAFTを作成し、対象会員版・操作主体を固定する。まだ退会実行しない。

閉域API。顧客/スタッフ/機械の役割・対象・用途はApplicationServiceで検証する。ブラウザから直接呼び出さない。Domainの返却値をControllerでAPIの表現へ変換する。 [会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別の検証済みOAuth2アクセストークン |
| 2 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同一主体・操作に対して一意。同じpayloadのみ再送可 |
| 3 | `Content-Type` | 文字列 | 必須、application/json | JSONリクエスト |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 必須、uuid | 会員基盤の内部ID。顧客ブラウザに露出しない。本人/スタッフの対象認可が必須。 |

### QueryParameters

なし

### RequestBody

#### 本人

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `expectedMemberVersion` | 整数 | 必須、int64、0以上 | DRAFT作成時の対象会員版 |

#### 代理

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `expectedMemberVersion` | 整数 | 必須、int64、0以上 | DRAFT作成時の対象会員版 |
| 2 | `caseRef` | 文字列 | 必須、最小1文字、最大100文字 | 本人確認済み窓口案件 |
| 3 | `reasonCode` | 文字列 | 必須、最小1文字、最大64文字 | 理由コード |

#### 本人の例

```json
{
  "expectedMemberVersion": 1
}
```

#### 代理の例

```json
{
  "expectedMemberVersion": 1,
  "caseRef": "CASE-000123",
  "reasonCode": "MEMBER_REQUEST"
}
```

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `Location` | 文字列 | 作成/受付したリソースURI、必須 |
| 2 | `ETag` | 文字列 | 対象リソースの版を表す強いETag、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `requestId` | 文字列 | 退会依頼ID、必須、uuid |
| 2 | `expiresAt` | 文字列 | 退会依頼有効期限、必須、date-time |
| 3 | `version` | 整数 | リソースの版、必須、int64、0以上 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `201` | 退会依頼DRAFT |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `409` | 状態・冪等キー競合または未完了取引 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 201 Created

```json
{
  "requestId": "33333333-3333-4333-8333-333333333333",
  "expiresAt": "2026-12-30T10:00:00Z",
  "version": 1
}
```

### 403 Forbidden（エラー例）

```json
{
  "code": "FORBIDDEN",
  "correlationId": "request-example-001"
}
```

エラーコード名は設計候補。入力PIIや生トークンは返さない。

[OpenAPI定義書](../member.openapi.json) ／ [会員API一覧](README.md)
