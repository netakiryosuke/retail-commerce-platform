# 会員通知宛先取得

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /members/{memberId}/notification-destination` |
| Audience | `member-internal` |
| 必要権限 | `member.notification.order OR member.notification.marketing` |

## 概要

送信直前に通知の業務目的・相関IDと会員状態/販促同意を照合。未確認の新メールではなく現在の確認済みメールを返す。送信不可は204。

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

### QueryParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `purpose` | 文字列 | 必須、`ORDER` / `MARKETING` | 通知の業務目的 |
| 2 | `notificationId` | 文字列 | 必須、uuid | 通知処理の識別子 |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

#### 200

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `verifiedEmail` | 文字列 | 確認済メール、必須、email |

#### 204

なし

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 現在の確認済メール |
| `204` | 退会済み・同意なし等、送信不可 |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 200 OK

```json
{
  "verifiedEmail": "member@example.test"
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
