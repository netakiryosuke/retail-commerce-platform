# EC checkoutの登録住所候補

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /internal/registered-address` |
| Audience | `member-internal` |
| 必要権限 | `ec.checkout.address` |

## 概要

ECの購入受付で会員登録住所を配送先候補として取得します。ECが保持する配送先・注文時スナップショットとは別です。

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
| 1 | `memberId` | 文字列 | 必須、uuid | 基盤間で使用する内部会員ID |
| 2 | `checkoutId` | 文字列 | 必須、uuid | ECの購入受付識別子 |

#### リクエスト例

```json
{
  "memberId": "22222222-2222-4222-8222-222222222222",
  "checkoutId": "55555555-5555-4555-8555-555555555555"
}
```

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明（書式） |
| --- | --- | --- | --- |
| 1 | `present` | 真偽値 | 登録住所が存在するか、必須 |
| 2 | `address` | 文字列 / null | 会員登録住所、必須 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 登録住所候補（ない場合present=false） |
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
  "present": true,
  "address": "東京都千代田区丸の内1-1-1"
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
