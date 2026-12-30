# 退会依頼取得

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /members/{memberId}/withdrawal-requests/{requestId}` |
| Audience | `member-api` / `member-admin-api` |
| 必要権限 | `member.withdraw（顧客） OR member.admin.withdrawal-inquiry（従業員）` |

## 概要

本人の場合は自身のみ、処理成立後のAPI閉鎖。従業員は本人確認済み案件と対象を照合し、監査する。

閉域API。顧客/スタッフ/機械の役割・対象・用途はApplicationServiceで検証する。ブラウザから直接呼び出さない。Domainの返却値をControllerでAPIの表現へ変換する。 [会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別の検証済みOAuth2アクセストークン |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 必須、uuid | 会員基盤の内部ID。顧客ブラウザに露出しない。本人/スタッフの対象認可が必須。 |
| 2 | `requestId` | 文字列 | 必須、uuid | 退会依頼ID |

### QueryParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `caseRef` | 文字列 | 任意、最小1文字、最大100文字 | 従業員必須、顧客指定禁止。窓口案件参照、自由入力PII不可。 |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `ETag` | 文字列 | 対象リソースの版を表す強いETag、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `requestId` | 文字列 | 退会依頼ID、必須、uuid |
| 2 | `status` | 文字列 | 会員または退会依頼の状態、必須、`DRAFT` / `PREPARING` / `ABORTING` / `REJECTED` / `COMMITTED` |
| 3 | `reasonCode` | 文字列 | 理由コード、任意、最小1文字、最大64文字 |
| 4 | `updatedAt` | 文字列 | 更新日時、必須、date-time |
| 5 | `version` | 整数 | リソースの版、必須、int64、0以上 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 処理状態 |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 200 OK

```json
{
  "requestId": "33333333-3333-4333-8333-333333333333",
  "status": "PREPARING",
  "updatedAt": "2026-12-30T10:00:00Z",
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
