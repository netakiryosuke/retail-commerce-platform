# ECの検証済顧客主体からmemberId解決

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /internal/resolve` |
| Audience | `member-internal` |
| 必要権限 | `ec.member.resolve` |

## 概要

ECバックから検証済み顧客のissuer/subjectを受け取り、内部会員IDを解決します。ブラウザの自己申告は受け付けません。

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
| 1 | `issuer` | 文字列 | 必須、uri、最大255文字 | 検証済みトークンのissuer |
| 2 | `subject` | 文字列 | 必須、最小1文字、最大255文字 | 検証済みトークンのsubject |

#### リクエスト例

```json
{
  "issuer": "https://id.example.test/realms/customer",
  "subject": "customer-example"
}
```

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明（書式） |
| --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 基盤間で使用する内部会員ID、uuid、必須 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 会員ID |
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
  "memberId": "22222222-2222-4222-8222-222222222222"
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
