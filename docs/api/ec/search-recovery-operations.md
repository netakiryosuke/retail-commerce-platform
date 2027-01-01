# 復旧対象検索

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /recovery-operations` |
| Audience | `ec-api` |
| 必要権限 | `recovery.read`（対象・actor権限を追加確認） |
| UC | 62 |

## 概要

運用専用、個人情報/生token非公開。

Private API。BFFまたは用途限定M2Mの検証済み主体・所有/状態を照合。本人指定のmemberIdは信用しない。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |

### PathParameters

なし

### QueryParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `status` | 文字列 | 任意 | 復旧状態 |
| `page` | 整数 | 任意、最小0 | ページ番号 |
| `size` | 整数 | 任意、最小1 | ページサイズ |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `content` | RecoveryOperation[] | 必須、最小0件、最大100件 | [単一照会](lookup-recovery-operation.md)と同じ認可済み属性 |
| `number` | 整数 | 必須、最小0 | ページ番号 |
| `size` | 整数 | 必須、最小1 | ページサイズ |
| `totalElements` | 整数 | 必須、最小0 | 全件数 |
| `totalPages` | 整数 | 必須、最小0 | 総ページ数 |

対象認可済みの運用スタッフに、該当する業務対象ID（該当なしはnull）・状態版を返す。`resultRef` は設計候補で、確認済み・公開許可済みのEC内部業務結果IDだけ。未観測・外部/秘匿値・非該当はnullとし、kind別許可値のPO合意前に実装しない。内部操作キー/外部冪等キー・ハッシュ・lease・PII/資格情報は返さず、結果IDがあることだけで成功と判断しない。

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 200 | 成功 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし・開示不可 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

```json
{
  "content": [
    {
      "id": "44444444-4444-4444-8444-444444444444",
      "checkoutId": "33333333-3333-4333-8333-333333333333",
      "orderId": null,
      "returnId": null,
      "closureRequestId": null,
      "kind": "AUTHORIZE",
      "state": "UNKNOWN",
      "resultRef": null,
      "nextAttemptAt": "2026-12-30T10:15:00Z",
      "attemptCount": 1,
      "version": 1,
      "lastErrorCode": "TIMEOUT"
    }
  ],
  "number": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

### エラー例

Content-Type: `application/problem+json`（[共通エラー契約](../PROBLEM_DETAILS.md)）

```json
{
  "type": "about:blank",
  "title": "Forbidden",
  "status": 403,
  "detail": "The requested operation is not permitted.",
  "instance": "urn:uuid:18bdaab1-e51a-4e4a-b1d0-95a3004a7b7e",
  "code": "FORBIDDEN",
  "correlationId": "example-001"
}
```

[OpenAPI](../ec.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../EC_API_ERD_USECASES.md)
