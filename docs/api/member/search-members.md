# 会員コード完全一致検索

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /admin/members/search` |
| Audience | `member-admin-api` |
| 必要権限 | `member.admin.search` |

## 概要

スタッフが会員コードを完全一致で検索します。最大1件のマスク済み情報のみ返します。退会済みは検索結果から除外します。

閉域API。ブラウザから直接呼び出さない。認証認可・処理責務・トランザクションは [会員詳細設計](../../MEMBER_API_ERD_USECASES.md) を参照。

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer <access token> | 用途別の検証済みOAuth2アクセストークン |
| 2 | `Content-Type` | 文字列 | 必須、application/json | JSONリクエスト |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberCode` | 文字列 | 必須、uuid | 会員向け表示コード |

#### リクエスト例

```json
{
  "memberCode": "11111111-1111-4111-8111-111111111111"
}
```

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明（書式） |
| --- | --- | --- | --- |
| 1 | `members` | 配列<オブジェクト> | 検索結果、最大1件、必須 |
| 2 | `members[].ref` | 文字列 | 事務処理用の会員参照ID、uuid、必須 |
| 3 | `members[].memberCode` | 文字列 | 会員向け表示コード、uuid、必須 |
| 4 | `members[].status` | 文字列 | 会員または退会依頼の状態、`PROVISIONAL` / `FULL`、必須 |
| 5 | `members[].maskedName` | 文字列 / null | マスク済み氏名（仮会員等はnull）、任意 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 最小マスク一覧 |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `409` | 状態・冪等キー競合または未完了取引 |
| `412` | 版不一致 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 200 OK

```json
{
  "members": [
    {
      "ref": "33333333-3333-4333-8333-333333333333",
      "memberCode": "11111111-1111-4111-8111-111111111111",
      "status": "FULL",
      "maskedName": "山**"
    }
  ]
}
```

### 404 Not Found（エラー例）

```json
{
  "code": "NOT_FOUND",
  "correlationId": "request-example-001"
}
```

エラーコードの名称は設計候補。実レスポンスはOpenAPIと共通エラー契約に整合させる。

[OpenAPI定義書](../member.openapi.json) ／ [会員API一覧](README.md)
