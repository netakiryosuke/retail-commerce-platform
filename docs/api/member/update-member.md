# 会員情報更新・本会員昇格

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /members/{memberId}` |
| Audience | `member-api` |
| 必要権限 | `member.promote（昇格） OR member.edit（編集）` |

## 概要

status=FULLとProfileを指定する場合は仮会員昇格、それ以外は本人の編集可能プロフィール/販促同意のみを変更。生年月日の変更、emailや任意状態変更は不可。両プロフィール/同意変更は1TX。

閉域API。顧客/スタッフ/機械の役割・対象・用途はApplicationServiceで検証する。ブラウザから直接呼び出さない。Domainの返却値をControllerでAPIの表現へ変換する。 [会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 用途別の検証済みOAuth2アクセストークン |
| 2 | `If-Match` | 文字列 | 必須、`^"[0-9]+"$` | 更新する対象リソースの直前の強いETag。 |
| 3 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同一主体・操作に対して一意。同じpayloadのみ再送可 |
| 4 | `Content-Type` | 文字列 | 必須、application/json | JSONリクエスト |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 必須、uuid | 会員基盤の内部ID。顧客ブラウザに露出しない。本人/スタッフの対象認可が必須。 |

### QueryParameters

なし

### RequestBody

#### FULL

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `status` | 文字列 | 必須、`FULL` | 会員または退会依頼の状態 |
| 2 | `profile` | オブジェクト | 必須 | 会員プロフィール |
| 3 | `profile.name` | 文字列 | 必須、最小1文字、最大100文字 | 氏名 |
| 4 | `profile.kana` | 文字列 | 必須、最小1文字、最大100文字 | 氏名カナ |
| 5 | `profile.birthDate` | 文字列 | 必須、date | 生年月日（登録後変更不可） |
| 6 | `profile.phone` | 文字列 | 必須、最小1文字、最大32文字 | 電話番号 |
| 7 | `profile.address` | 文字列 | 必須、最小1文字、最大500文字 | 会員登録住所 |
| 8 | `profile.gender` | 文字列 / null | 任意、最大32文字 | 性別（未回答可） |

#### 形式2

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `profile` | オブジェクト | 任意、項目1件以上 | 会員プロフィール |
| 2 | `profile.name` | 文字列 | 任意、最小1文字、最大100文字 | 氏名 |
| 3 | `profile.kana` | 文字列 | 任意、最小1文字、最大100文字 | 氏名カナ |
| 4 | `profile.phone` | 文字列 | 任意、最小1文字、最大32文字 | 電話番号 |
| 5 | `profile.address` | 文字列 | 任意、最小1文字、最大500文字 | 会員登録住所 |
| 6 | `profile.gender` | 文字列 / null | 任意、最大32文字 | 性別（未回答可） |
| 7 | `marketingConsent` | オブジェクト | 任意、項目1件以上 | 販促同意の変更 |
| 8 | `marketingConsent.newsletter` | 真偽値 | 任意 | メルマガ同意 |
| 9 | `marketingConsent.directMail` | 真偽値 | 任意 | DM同意 |

#### FULLの例

```json
{
  "status": "FULL",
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

#### 形式2の例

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

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `ETag` | 文字列 | 会員版を表す強いETag、必須 |

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `view` | 文字列 | 会員表現の範囲、必須、`DETAIL` |
| 2 | `member` | オブジェクト | 会員状態、必須 |
| 3 | `member.status` | 文字列 | 会員または退会依頼の状態、必須、`PROVISIONAL` / `FULL` / `WITHDRAWN` |
| 4 | `member.version` | 整数 | リソースの版、必須、int64、0以上 |
| 5 | `member.withdrawalPending` | 真偽値 | 退会処理中か、必須 |
| 6 | `member.memberId` | 文字列 | 内部会員ID（BFF内のみ）、必須、uuid |
| 7 | `profile` | オブジェクト / null | 会員プロフィール、必須 |
| 8 | `profile.name` | 文字列 | 氏名、必須、最小1文字、最大100文字 |
| 9 | `profile.kana` | 文字列 | 氏名カナ、必須、最小1文字、最大100文字 |
| 10 | `profile.birthDate` | 文字列 | 生年月日（登録後変更不可）、必須、date |
| 11 | `profile.phone` | 文字列 | 電話番号、必須、最小1文字、最大32文字 |
| 12 | `profile.address` | 文字列 | 会員登録住所、必須、最小1文字、最大500文字 |
| 13 | `profile.gender` | 文字列 / null | 性別（未回答可）、任意、最大32文字 |
| 14 | `consent` | オブジェクト | 規約・販促同意、必須 |
| 15 | `consent.termsVersion` | 文字列 | 規約版、必須、最小1文字、最大64文字 |
| 16 | `consent.acceptedAt` | 文字列 | 規約同意日時、必須、date-time |
| 17 | `consent.newsletter` | 真偽値 | メルマガ同意、必須 |
| 18 | `consent.directMail` | 真偽値 | DM同意、必須 |
| 19 | `verifiedEmail` | 文字列 / null | 確認済メール、必須、email |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 更新済会員のDETAIL表現 |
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
  "view": "DETAIL",
  "member": {
    "status": "FULL",
    "version": 1,
    "withdrawalPending": false,
    "memberId": "22222222-2222-4222-8222-222222222222"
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

### 403 Forbidden（エラー例）

```json
{
  "code": "FORBIDDEN",
  "correlationId": "request-example-001"
}
```

エラーコード名は設計候補。入力PIIや生トークンは返さない。

[OpenAPI定義書](../member.openapi.json) ／ [会員API一覧](README.md)
