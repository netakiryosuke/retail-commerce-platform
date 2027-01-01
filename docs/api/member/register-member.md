# 会員登録

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /members` |
| Audience | `member-api` |
| 必要権限 | `member.register` |

## 概要

同じPOST /membersに異なるRequestBodyの型（仮：同意のみ、本：同意＋プロフィール）。一つのControllerがbodyをoneOfで識別し、MemberRegistrationApplicationService.registerのオーバーロードへ。認証主体はApplicationService内で取得する。

仮/直接本登録は同じREGISTER名前空間。新規登録時に現行受理規約版を検証し、同意時刻はサーバー確定。同一キー・正規化済み登録業務入力（仮/本種別・規約版・販促同意・本登録Profile）の成功結果は初回成功から7日間、現在認可と会員版が一致すれば201・同じ会員ID/版・Location/ETagを返す。後の版変更・別業務入力・未削除期限切れ記録は409、退会/認可喪失403。元PII本文の複製はしない。

閉域API。認可はApplicationServiceのMethod Security、画面表示に不要な情報はBFFで整形し、権限のない個人情報はAPI側で出力しない。[会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 検証済みOAuth2アクセストークン |
| 2 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同一主体・操作に対して一意。同じ正規化済み業務入力のみ再送可 |
| 3 | `Content-Type` | 文字列 | 必須、application/json | リクエスト形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

#### 仮会員登録

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `consent` | オブジェクト | 必須 | 規約・販促同意（変更は販促同意だけ） |
| 2 | `consent.termsVersion` | 文字列 | 必須、最小1文字、最大64文字 | 規約版 |
| 3 | `consent.newsletter` | 真偽値 | 任意、省略時 false | メルマガ受信同意 |
| 4 | `consent.directMail` | 真偽値 | 任意、省略時 false | DM同意 |

#### 本会員登録

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `consent` | オブジェクト | 必須 | 規約・販促同意（変更は販促同意だけ） |
| 2 | `consent.termsVersion` | 文字列 | 必須、最小1文字、最大64文字 | 規約版 |
| 3 | `consent.newsletter` | 真偽値 | 任意、省略時 false | メルマガ受信同意 |
| 4 | `consent.directMail` | 真偽値 | 任意、省略時 false | DM同意 |
| 5 | `profile` | オブジェクト | 必須 | 会員プロフィール（権限のある場合） |
| 6 | `profile.name` | 文字列 | 必須、最小1文字、最大100文字 | 氏名 |
| 7 | `profile.kana` | 文字列 | 必須、最小1文字、最大100文字 | 氏名カナ |
| 8 | `profile.birthDate` | 文字列 | 必須、date | 生年月日（登録後変更不可） |
| 9 | `profile.phone` | 文字列 | 必須、最小1文字、最大32文字 | 電話番号 |
| 10 | `profile.address` | 文字列 | 必須、最小1文字、最大500文字 | 登録住所 |
| 11 | `profile.gender` | 文字列 / null | 任意、最大32文字 | 性別（未回答可） |

#### 仮会員登録の例

```json
{
  "consent": {
    "termsVersion": "2026-12",
    "newsletter": false,
    "directMail": false
  }
}
```

#### 本会員登録の例

```json
{
  "consent": {
    "termsVersion": "2026-12",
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

## レスポンス

### 正常系 ResponseHeader

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `Location` | 文字列 | 作成/受付したリソースURI、必須 |
| 2 | `ETag` | 文字列 | 会員版を表す強いETag、必須 |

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
| `201` | 登録成立 |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `409` | 状態・冪等キー競合、再送成功版からの変更、期限切れ記録または未完了取引 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 201 Created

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
