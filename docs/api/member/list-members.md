# 会員一覧取得

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /members` |
| Audience | `member-api` / `member-admin-api` |
| 必要権限 | `member.read（顧客） OR member.admin.search（従業員）` |

## 概要

顧客は検証済み本人の範囲のみ、スタッフは認可された会員の複数取得（会員コード・状態は任意条件）。検索条件はquery、0始まりのpage/sizeでページング。会員コード検索と通常一覧は退会済みを除外。PII権限のないスタッフはAPIで個人情報を返さない。表示目的の整形はBFF。

閉域API。認可はApplicationServiceのMethod Security、画面表示に不要な情報はBFFで整形し、権限のない個人情報はAPI側で出力しない。[会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 検証済みOAuth2アクセストークン |

### PathParameters

なし

### QueryParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberCode` | 文字列 | 任意、uuid | 会員表示用業務コード（正本memberIdとは別）の既存完全一致条件。本人検索には指定不可。 |
| 2 | `status` | 文字列 | 任意、`PROVISIONAL` / `FULL` | 仮/本会員の検索条件。省略は両方。 |
| 3 | `page` | 整数 | 任意、0以上、省略時 0 | 0始まりのページ |
| 4 | `size` | 整数 | 任意、1以上、100以下、省略時 20 | ページサイズ（最大100） |

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `content` | 配列<オブジェクト> | 会員のページ内一覧、必須、最大100件 |
| 2 | `content[].memberId` | 文字列 | 内部会員ID（BFF内のみ）、必須、uuid |
| 3 | `content[].memberCode` | 文字列 | 会員表示コード、任意、uuid |
| 4 | `content[].status` | 文字列 | 会員または退会処理状態、必須、`PROVISIONAL` / `FULL` / `WITHDRAWN` |
| 5 | `content[].version` | 整数 | リソース版、必須、int64、0以上 |
| 6 | `content[].withdrawalPending` | 真偽値 | 退会処理中、必須 |
| 7 | `content[].profile` | オブジェクト / null | 会員プロフィール（権限のある場合）、任意 |
| 8 | `content[].profile.name` | 文字列 | 氏名、必須、最小1文字、最大100文字 |
| 9 | `content[].profile.kana` | 文字列 | 氏名カナ、必須、最小1文字、最大100文字 |
| 10 | `content[].profile.birthDate` | 文字列 | 生年月日（登録後変更不可）、必須、date |
| 11 | `content[].profile.phone` | 文字列 | 電話番号、必須、最小1文字、最大32文字 |
| 12 | `content[].profile.address` | 文字列 | 登録住所、必須、最小1文字、最大500文字 |
| 13 | `content[].profile.gender` | 文字列 / null | 性別（未回答可）、任意、最大32文字 |
| 14 | `content[].consent` | オブジェクト | 規約・販促同意（変更は販促同意だけ）、任意 |
| 15 | `content[].consent.termsVersion` | 文字列 | 規約版、必須、最小1文字、最大64文字 |
| 16 | `content[].consent.acceptedAt` | 文字列 | サーバー確定同意日時、必須、date-time |
| 17 | `content[].consent.newsletter` | 真偽値 | メルマガ受信同意、必須 |
| 18 | `content[].consent.directMail` | 真偽値 | DM同意、必須 |
| 19 | `content[].verifiedEmail` | 文字列 / null | IdP確認済みアドレス（権限のある場合）、任意、email |
| 20 | `page` | 整数 | 0始まりのページ番号、必須、0以上 |
| 21 | `size` | 整数 | ページサイズ、必須、1以上、100以下 |
| 22 | `totalElements` | 整数 | 認可・検索条件内の全件数、必須、int64、0以上 |
| 23 | `totalPages` | 整数 | 総ページ数、必須、0以上 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 会員のページ結果（認可範囲内） |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 200 OK

```json
{
  "content": [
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
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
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
