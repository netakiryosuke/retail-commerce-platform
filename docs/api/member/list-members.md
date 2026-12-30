# 会員一覧取得

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /members` |
| Audience | `member-api` / `member-admin-api` |
| 必要権限 | `member.read（顧客） OR member.admin.search（従業員）` |

## 概要

顧客はmemberCode指定不可・現在の検証済み主体に一致する自身のみ（未登録は空配列）。スタッフはmemberCode完全一致必須、search権限と監査、退会済み検索不可。最大1件。本人/スタッフで異なる検索条件を認可する。

閉域API。顧客/スタッフ/機械の役割・対象・用途はApplicationServiceで検証する。ブラウザから直接呼び出さない。Domainの返却値をControllerでAPIの表現へ変換する。 [会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別の検証済みOAuth2アクセストークン |

### PathParameters

なし

### QueryParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberCode` | 文字列 | 任意、uuid | スタッフは必須、顧客は指定禁止 |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `members` | 配列<オブジェクト> | 会員の一致結果（最大1件）、必須、最大1件 |
| 2 | `members[].memberCode` | 文字列 | 会員表示用コード、必須、uuid |
| 3 | `members[].status` | 文字列 | 会員または退会依頼の状態、必須、`PROVISIONAL` / `FULL` |
| 4 | `members[].maskedName` | 文字列 / null | マスク済氏名、任意 |
| 5 | `members[].memberId` | 文字列 | 内部会員ID（BFF内のみ）、必須、uuid |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 会員一覧（最大1件、最小項目） |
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
      "memberCode": "11111111-1111-4111-8111-111111111111",
      "status": "FULL",
      "maskedName": "山**",
      "memberId": "22222222-2222-4222-8222-222222222222"
    }
  ]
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
