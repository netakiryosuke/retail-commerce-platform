# 会員認証関連の取得

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /member-identities` |
| Audience | `member-internal` |
| 必要権限 | `ec.member.resolve` |

## 概要

独立IdentityLink集約の一意なissuer/subjectで照会。用途別認可済みECバックが検証済み顧客トークンから抽出した値のみ。最大1件、退会済み・未登録は空配列。検索条件はアクセスログ/監視に出力しない。ブラウザの自己申告値は受け付けない。

閉域API。認可はApplicationServiceのMethod Security、画面表示に不要な情報はBFFで整形し、権限のない個人情報はAPI側で出力しない。[会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 検証済みOAuth2アクセストークン |

### PathParameters

なし

### QueryParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `issuer` | 文字列 | 必須、uri、最大255文字 | 検証済み顧客トークンのissuer |
| 2 | `subject` | 文字列 | 必須、最小1文字、最大255文字 | 検証済み顧客トークンのsubject |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `members` | 配列<オブジェクト> | 認証関連の検索結果、必須、最大1件 |
| 2 | `members[].memberId` | 文字列 | 内部会員ID（BFF内のみ）、必須、uuid |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 該当する有効な内部会員ID（最大1件） |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 200 OK

```json
{
  "members": [
    {
      "memberId": "22222222-2222-4222-8222-222222222222"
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

エラーコード名は設計候補。入力PIIや生トークンは返さない。

[OpenAPI定義書](../member.openapi.json) ／ [会員API一覧](README.md)
