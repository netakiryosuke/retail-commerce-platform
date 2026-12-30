# 仮・直接本登録

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /me/registrations` |
| Audience | `member-api` |
| 必要権限 | `member.register` |

## 概要

未登録かつメール確認済みの顧客を仮会員または本会員として登録します。仮会員の本登録は昇格APIを使用します。会員ID・IdP subjectを本文に指定できません。

閉域API。ブラウザから直接呼び出さない。認証認可・処理責務・トランザクションは [会員詳細設計](../../MEMBER_API_ERD_USECASES.md) を参照。

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer <access token> | 用途別の検証済みOAuth2アクセストークン |
| 2 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同一主体・操作に対して一意。同じpayloadのみ再送可 |
| 3 | `Content-Type` | 文字列 | 必須、application/json | JSONリクエスト |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

#### PROVISIONAL

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `kind` | 文字列 | 必須、`PROVISIONAL` | 登録区分 |
| 2 | `consent` | オブジェクト | 必須 | 規約・販促同意情報 |
| 3 | `consent.termsVersion` | 文字列 | 必須、最小1文字、最大64文字 | 同意する利用規約の版 |
| 4 | `consent.newsletter` | 真偽値 | 任意、省略時 false | メールマガジン受信同意 |
| 5 | `consent.directMail` | 真偽値 | 任意、省略時 false | DM送付同意 |

#### FULL

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `kind` | 文字列 | 必須、`FULL` | 登録区分 |
| 2 | `consent` | オブジェクト | 必須 | 規約・販促同意情報 |
| 3 | `consent.termsVersion` | 文字列 | 必須、最小1文字、最大64文字 | 同意する利用規約の版 |
| 4 | `consent.newsletter` | 真偽値 | 任意、省略時 false | メールマガジン受信同意 |
| 5 | `consent.directMail` | 真偽値 | 任意、省略時 false | DM送付同意 |
| 6 | `profile` | オブジェクト | 必須 | 会員プロフィール |
| 7 | `profile.name` | 文字列 | 必須、最小1文字、最大100文字 | 氏名 |
| 8 | `profile.kana` | 文字列 | 必須、最小1文字、最大100文字 | 氏名カナ |
| 9 | `profile.birthDate` | 文字列 | 必須、date | 生年月日（登録後は変更不可） |
| 10 | `profile.phone` | 文字列 | 必須、最小1文字、最大32文字 | 電話番号 |
| 11 | `profile.address` | 文字列 | 必須、最小1文字、最大500文字 | 会員登録住所 |
| 12 | `profile.gender` | 文字列 / null | 任意、最大32文字 | 性別（未回答可） |

#### PROVISIONAL

```json
{
  "kind": "PROVISIONAL",
  "consent": {
    "termsVersion": "2026-12",
    "newsletter": false,
    "directMail": false
  }
}
```

#### FULL

```json
{
  "kind": "FULL",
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

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明（書式） |
| --- | --- | --- | --- |
| 1 | `memberCode` | 文字列 | 会員向け表示コード、uuid、必須 |
| 2 | `status` | 文字列 | 会員または退会依頼の状態、`PROVISIONAL` / `FULL`、必須 |
| 3 | `version` | 整数 | 会員版（楽観ロック用）、int64、0以上、必須 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `201` | 登録成立 |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `409` | 状態・冪等キー競合または未完了取引 |
| `412` | 版不一致 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 201 Created

```json
{
  "memberCode": "11111111-1111-4111-8111-111111111111",
  "status": "FULL",
  "version": 1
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
