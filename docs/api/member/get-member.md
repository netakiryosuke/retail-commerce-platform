# 会員詳細・状態取得

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /members/{memberId}` |
| Audience | `member-api` / `member-admin-api` |
| 必要権限 | `member.read（顧客本人） OR member.admin.status / member.admin.detail（従業員、権限範囲に応じる）` |

## 概要

本人または対象会員の閲覧権限を持つ従業員が会員を取得する。view指定なし。同じMember表現。PII閲覧権限がなければprofile/consent/verifiedEmail等の個人情報を返さない（アプリ層の対象・権限確認とAPIの認可済み表現）。正常な表示上のオーバーフェッチはBFFで整形。退会済みは限定スタッフのみ、会員コード・PIIなし。

閉域API。認可はApplicationServiceのMethod Security、画面表示に不要な情報はBFFで整形し、権限のない個人情報はAPI側で出力しない。[会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 検証済みOAuth2アクセストークン |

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
| 1 | `ETag` | 文字列 | 会員版を表す強いETag、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 内部会員ID（BFF内のみ）、必須、uuid |
| 2 | `memberCode` | 文字列 | 会員表示コード、任意、uuid |
| 3 | `status` | 文字列 | 会員または退会処理状態、必須、`PROVISIONAL` / `FULL` / `WITHDRAWN` |
| 4 | `version` | 整数 | リソース版、必須、int64、0以上 |
| 5 | `withdrawalPending` | 真偽値 | 退会処理中、必須 |
| 6 | `profile` | オブジェクト / null | 会員プロフィール（権限のある場合）、任意 |
| 7 | `profile.name` | 文字列 | 氏名、必須、最小1文字、最大100文字 |
| 8 | `profile.kana` | 文字列 | 氏名カナ、必須、最小1文字、最大100文字 |
| 9 | `profile.birthDate` | 文字列 | 生年月日（登録後変更不可）、必須、date |
| 10 | `profile.phone` | 文字列 | 電話番号、必須、最小1文字、最大32文字 |
| 11 | `profile.address` | 文字列 | 登録住所、必須、最小1文字、最大500文字 |
| 12 | `profile.gender` | 文字列 / null | 性別（未回答可）、任意、最大32文字 |
| 13 | `consent` | オブジェクト | 規約・販促同意（変更は販促同意だけ）、任意 |
| 14 | `consent.termsVersion` | 文字列 | 規約版、必須、最小1文字、最大64文字 |
| 15 | `consent.acceptedAt` | 文字列 | サーバー確定同意日時、必須、date-time |
| 16 | `consent.newsletter` | 真偽値 | メルマガ受信同意、必須 |
| 17 | `consent.directMail` | 真偽値 | DM同意、必須 |
| 18 | `verifiedEmail` | 文字列 / null | IdP確認済みアドレス（権限のある場合）、任意、email |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 認可された会員表現 |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 200 OK

```json
{
  "memberId": "22222222-2222-4222-8222-222222222222",
  "memberCode": "11111111-1111-4111-8111-111111111111",
  "status": "FULL",
  "version": 1,
  "withdrawalPending": false,
  "profile": {
    "name": "山田 太郎",
    "kana": "ヤマダ タロウ",
    "birthDate": "1990-01-01",
    "phone": "09000000000",
    "address": "東京都千代田区丸の内1-1-1",
    "gender": null
  },
  "consent": {
    "termsVersion": "2026-12",
    "acceptedAt": "2026-12-30T10:00:00Z",
    "newsletter": false,
    "directMail": false
  },
  "verifiedEmail": "member@example.test"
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
