# 本人プロフィール・販促同意変更

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /me` |
| Audience | `member-api` |
| 必要権限 | `member.edit` |

## 概要

認証済み本人のプロフィールまたは販促同意を変更します。生年月日、会員コード、ログインメールは変更不可です。プロフィール変更は本会員のみ。

閉域API。ブラウザから直接呼び出さない。認証認可・処理責務・トランザクションは [会員詳細設計](../../MEMBER_API_ERD_USECASES.md) を参照。

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer <access token> | 用途別の検証済みOAuth2アクセストークン |
| 2 | `If-Match` | 文字列 | 必須、`^"[0-9]+"$` | 直前に取得した強いETag（会員版） |
| 3 | `Content-Type` | 文字列 | 必須、application/json | JSONリクエスト |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `profile` | オブジェクト | 任意、変更項目1件以上 | 会員プロフィール |
| 2 | `profile.name` | 文字列 | 任意、最小1文字、最大100文字 | 氏名 |
| 3 | `profile.kana` | 文字列 | 任意、最小1文字、最大100文字 | 氏名カナ |
| 4 | `profile.phone` | 文字列 | 任意、最小1文字、最大32文字 | 電話番号 |
| 5 | `profile.address` | 文字列 | 任意、最小1文字、最大500文字 | 会員登録住所 |
| 6 | `profile.gender` | 文字列 / null | 任意、最大32文字 | 性別（未回答可） |
| 7 | `marketingConsent` | オブジェクト | 任意、変更項目1件以上 | 変更対象の販促同意 |
| 8 | `marketingConsent.newsletter` | 真偽値 | 任意 | メールマガジン受信同意 |
| 9 | `marketingConsent.directMail` | 真偽値 | 任意 | DM送付同意 |

#### リクエスト例

```json
{
  "profile": {
    "name": "山田 太郎",
    "kana": "ヤマダ タロウ",
    "phone": "09000000000",
    "address": "東京都千代田区丸の内1-1-1",
    "gender": null
  },
  "marketingConsent": {
    "newsletter": false,
    "directMail": false
  }
}
```

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明（書式） |
| --- | --- | --- | --- |
| 1 | `ETag` | 文字列 | 会員版、強いETag（例：\"1\"）、必須 |

### 正常系 ResponseBody

#### PROVISIONAL

| | 項目名 | 型 | 説明（書式） |
| --- | --- | --- | --- |
| 1 | `memberCode` | 文字列 | 会員向け表示コード、uuid、必須 |
| 2 | `status` | 文字列 | 会員または退会依頼の状態、`PROVISIONAL`、必須 |
| 3 | `version` | 整数 | 会員版（楽観ロック用）、int64、0以上、必須 |
| 4 | `verifiedEmail` | 文字列 | IdP確認済みメールアドレス、email、必須 |
| 5 | `consent` | オブジェクト | 規約・販促同意情報、必須 |
| 6 | `consent.termsVersion` | 文字列 | 同意する利用規約の版、最小1文字、最大64文字、必須 |
| 7 | `consent.acceptedAt` | 文字列 | 利用規約同意確定日時、date-time、必須 |
| 8 | `consent.newsletter` | 真偽値 | メールマガジン受信同意、必須 |
| 9 | `consent.directMail` | 真偽値 | DM送付同意、必須 |

#### FULL

| | 項目名 | 型 | 説明（書式） |
| --- | --- | --- | --- |
| 1 | `memberCode` | 文字列 | 会員向け表示コード、uuid、必須 |
| 2 | `status` | 文字列 | 会員または退会依頼の状態、`FULL`、必須 |
| 3 | `version` | 整数 | 会員版（楽観ロック用）、int64、0以上、必須 |
| 4 | `verifiedEmail` | 文字列 | IdP確認済みメールアドレス、email、必須 |
| 5 | `consent` | オブジェクト | 規約・販促同意情報、必須 |
| 6 | `consent.termsVersion` | 文字列 | 同意する利用規約の版、最小1文字、最大64文字、必須 |
| 7 | `consent.acceptedAt` | 文字列 | 利用規約同意確定日時、date-time、必須 |
| 8 | `consent.newsletter` | 真偽値 | メールマガジン受信同意、必須 |
| 9 | `consent.directMail` | 真偽値 | DM送付同意、必須 |
| 10 | `profile` | オブジェクト | 会員プロフィール、必須 |
| 11 | `profile.name` | 文字列 | 氏名、最小1文字、最大100文字、必須 |
| 12 | `profile.kana` | 文字列 | 氏名カナ、最小1文字、最大100文字、必須 |
| 13 | `profile.birthDate` | 文字列 | 生年月日（登録後は変更不可）、date、必須 |
| 14 | `profile.phone` | 文字列 | 電話番号、最小1文字、最大32文字、必須 |
| 15 | `profile.address` | 文字列 | 会員登録住所、最小1文字、最大500文字、必須 |
| 16 | `profile.gender` | 文字列 / null | 性別（未回答可）、最大32文字、任意 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 更新 |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `409` | 状態・冪等キー競合または未完了取引 |
| `412` | 版不一致 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 200 OK

#### PROVISIONAL

```json
{
  "memberCode": "11111111-1111-4111-8111-111111111111",
  "status": "PROVISIONAL",
  "version": 1,
  "verifiedEmail": "member@example.test",
  "consent": {
    "termsVersion": "2026-12",
    "acceptedAt": "2026-12-30T10:00:00Z",
    "newsletter": false,
    "directMail": false
  }
}
```

#### FULL

```json
{
  "memberCode": "11111111-1111-4111-8111-111111111111",
  "status": "FULL",
  "version": 1,
  "verifiedEmail": "member@example.test",
  "consent": {
    "termsVersion": "2026-12",
    "acceptedAt": "2026-12-30T10:00:00Z",
    "newsletter": false,
    "directMail": false
  },
  "profile": {
    "name": "山田 太郎",
    "kana": "ヤマダ タロウ",
    "birthDate": "1990-01-01",
    "phone": "09000000000",
    "address": "東京都千代田区丸の内1-1-1",
    "gender": null
  }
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
