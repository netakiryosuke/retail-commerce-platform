# 会員の詳細照会

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /admin/members/{ref}` |
| Audience | `member-admin-api` |
| 必要権限 | `member.admin.detail` |

## 概要

権限を持つスタッフが会員詳細を照会します。退会済みや仮会員は非保持のプロフィールやメールがnullになります。

閉域API。ブラウザから直接呼び出さない。認証認可・処理責務・トランザクションは [会員詳細設計](../../MEMBER_API_ERD_USECASES.md) を参照。

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer <access token> | 用途別の検証済みOAuth2アクセストークン |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `ref` | 文字列 | 必須、uuid | 事務処理用の会員参照ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明（書式） |
| --- | --- | --- | --- |
| 1 | `ETag` | 文字列 | 会員版、強いETag（例：\"1\"）、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明（書式） |
| --- | --- | --- | --- |
| 1 | `member` | オブジェクト | 会員状態情報、必須 |
| 2 | `member.ref` | 文字列 | 事務処理用の会員参照ID、uuid、必須 |
| 3 | `member.status` | 文字列 | 会員または退会依頼の状態、`PROVISIONAL` / `FULL` / `WITHDRAWN`、必須 |
| 4 | `member.version` | 整数 | 会員版（楽観ロック用）、int64、0以上、必須 |
| 5 | `member.withdrawalPending` | 真偽値 | 退会手続き中か、必須 |
| 6 | `profile` | オブジェクト / null | 会員プロフィール、必須 |
| 7 | `profile.name` | 文字列 | 氏名、最小1文字、最大100文字、必須 |
| 8 | `profile.kana` | 文字列 | 氏名カナ、最小1文字、最大100文字、必須 |
| 9 | `profile.birthDate` | 文字列 | 生年月日（登録後は変更不可）、date、必須 |
| 10 | `profile.phone` | 文字列 | 電話番号、最小1文字、最大32文字、必須 |
| 11 | `profile.address` | 文字列 | 会員登録住所、最小1文字、最大500文字、必須 |
| 12 | `profile.gender` | 文字列 / null | 性別（未回答可）、最大32文字、任意 |
| 13 | `consent` | オブジェクト | 規約・販促同意情報、必須 |
| 14 | `consent.termsVersion` | 文字列 | 同意する利用規約の版、最小1文字、最大64文字、必須 |
| 15 | `consent.acceptedAt` | 文字列 | 利用規約同意確定日時、date-time、必須 |
| 16 | `consent.newsletter` | 真偽値 | メールマガジン受信同意、必須 |
| 17 | `consent.directMail` | 真偽値 | DM送付同意、必須 |
| 18 | `verifiedEmail` | 文字列 / null | IdP確認済みメールアドレス、email、必須 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 権限範囲に応じた詳細 |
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
  "member": {
    "ref": "33333333-3333-4333-8333-333333333333",
    "status": "FULL",
    "version": 1,
    "withdrawalPending": false
  },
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

### 404 Not Found（エラー例）

```json
{
  "code": "NOT_FOUND",
  "correlationId": "request-example-001"
}
```

エラーコードの名称は設計候補。実レスポンスはOpenAPIと共通エラー契約に整合させる。

[OpenAPI定義書](../member.openapi.json) ／ [会員API一覧](README.md)
