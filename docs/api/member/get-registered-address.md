# 会員登録住所取得

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /members/{memberId}/registered-address` |
| Audience | `member-internal` |
| 必要権限 | `ec.checkout.address` |

## 概要

EC購入受付の本人登録住所候補。EC側の配送先・注文スナップショットとは別。用途限定の購入受付を照合する。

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
| 1 | `checkoutId` | 文字列 | 必須、uuid | ECの購入受付ID |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `present` | 真偽値 | 登録住所が存在するか、必須 |
| 2 | `address` | 文字列 / null | 会員登録住所、必須 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 登録住所候補（なければpresent=false） |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 200 OK

```json
{
  "present": true,
  "address": "東京都千代田区丸の内1-1-1"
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
