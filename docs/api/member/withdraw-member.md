# 会員退会（論理削除）

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `DELETE /members/{memberId}` |
| Audience | `member-api` / `member-admin-api` |
| 必要権限 | `member.withdraw（顧客） OR member.admin.delegated-withdraw（従業員）` |

## 概要

本人または本人確認済み委任スタッフが退会を確定する。承認申請ではない。DELETEで未完了取引を確認し、退会処理を永続記録しEC/ポイント調整後に会員を論理削除・PIIマスク。204成立、202処理中（Locationで照会）、409未完了取引/競合。直近再認証/MFA、対象会員のIf-Match・同一操作キー。代理caseRef/reasonCodeを必須とする。DELETE bodyなし。 BFFサーバーが確認画面で生成・表示したUUIDをIdempotency-Key兼受付番号として使用。応答喪失時は本人確認済み窓口で照会。

閉域API。認可はApplicationServiceのMethod Security、画面表示に不要な情報はBFFで整形し、権限のない個人情報はAPI側で出力しない。[会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 検証済みOAuth2アクセストークン |
| 2 | `If-Match` | 文字列 | 必須、`^"[0-9]+"$` | 更新する対象リソースの直前の強いETag。 |
| 3 | `Idempotency-Key` | 文字列 | 必須、標準uuid（小文字ハイフン付き36字） | BFFサーバーが最終送信前に生成・表示する受付番号。受付時に認証済み対象・操作へ固定。 |
| 4 | `X-Case-Ref` | 文字列 | 任意、最小1文字、最大100文字 | 代理退会時必須、本人指定禁止。本人確認済み窓口案件参照。 |
| 5 | `X-Reason-Code` | 文字列 | 任意、最小1文字、最大64文字 | 代理退会時必須、本人指定禁止。運用理由コード。 |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 必須、uuid | 会員基盤の内部ID。顧客ブラウザに露出しない。呼出主体ごとの対象認可が必須。 |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `Location` | 文字列 | 作成/受付したリソースURI、必須 |

### 正常系 ResponseBody

#### 202

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `requestId` | 文字列 | 退会処理識別子、必須、標準uuid（小文字ハイフン付き36字） |
| 2 | `status` | 文字列 | 会員または退会処理状態、必須、`PREPARING` / `ABORTING` / `REJECTED` / `COMMITTED` |
| 3 | `reasonCode` | 文字列 | 業務理由コード、任意、最小1文字、最大64文字 |
| 4 | `updatedAt` | 文字列 | 更新日時、必須、date-time |
| 5 | `version` | 整数 | リソース版、必須、int64、0以上 |

#### 204

なし

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `202` | 退会調整中 |
| `204` | 退会成立 |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `409` | 未完了取引・退会競合・冪等キー競合 |
| `412` | 版不一致 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 202 Accepted

```json
{
  "requestId": "33333333-3333-4333-8333-333333333333",
  "status": "PREPARING",
  "updatedAt": "2026-12-30T10:00:00Z",
  "version": 1
}
```

### 204 No Content

レスポンスボディなし。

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
