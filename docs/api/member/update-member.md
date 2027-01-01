# 会員情報更新・本会員昇格

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `PATCH /members/{memberId}` |
| Audience | `member-api` |
| 必要権限 | `(member.read AND member.promote)（昇格） OR (member.read AND member.edit)（編集）` |

## 概要

JSON Merge Patch (RFC 7396)。Controllerは既存の本人照会lookupで取得した現在のMemberの許可表現に適用し、変更候補のMemberへ変換。対応する操作権限とmember.readを両方要求し、READ不足も403。status=FULL+必須profileは仮→本の昇格、それ以外はプロフィール/販促同意変更のみ。ApplicationServiceは対象、版、状態、生年月日/会員ID/code等の不変項目を再照合。禁止項目・必須項目null・型違いは422。gender:nullは性別未回答として消去。

元のbodyに `status: FULL` と必須profileを明示した場合はPROMOTE、それ以外はUPDATE（プロフィール/販促同意）。再送時も元bodyで操作名を判別。昇格では初回同意版/時刻・現在販促同意を維持。同一主体・操作・対象・キー・元If-Match・正規化後の完成Memberの全編集可能業務属性が一致すれば、異なるPATCHでも成功記録の7日間は同一再送とする（昇格は必須Profile）。現在認可と成功時の会員版が一致すれば新たに更新せず200を返す。後の版変更、別業務結果・未削除期限切れ記録409、退会/認可喪失403。同一成功再送では通常のIf-Match照合や昇格前状態検査を先行させない。別キーの新規操作は現在版・候補の基礎版との通常のIf-Match照合、不一致412。元PII本文の複製はしない。

閉域API。認可はApplicationServiceのMethod Security、画面表示に不要な情報はBFFで整形し、権限のない個人情報はAPI側で出力しない。[会員詳細設計](../../MEMBER_API_ERD_USECASES.md)

## リクエスト

### RequestHeader

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `Authorization` | 文字列 | 必須、Bearer access token | 検証済みOAuth2アクセストークン |
| 2 | `If-Match` | 文字列 | 必須、`^"[0-9]+"$` | 更新する対象リソースの直前の強いETag。 |
| 3 | `Idempotency-Key` | 文字列 | 必須、最小16文字、最大128文字 | 同一主体・操作に対して一意。同じ元If-Match・正規化済み業務結果のみ再送可 |
| 4 | `Content-Type` | 文字列 | 必須、application/merge-patch+json | リクエスト形式 |

### PathParameters

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 必須、uuid | 会員基盤の内部ID。顧客ブラウザに露出しない。呼出主体ごとの対象認可が必須。 |

### QueryParameters

なし

### RequestBody

#### 本会員昇格

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `status` | 文字列 | 必須、`FULL` | 会員または退会処理状態 |
| 2 | `profile` | オブジェクト | 必須 | 会員プロフィール（権限のある場合） |
| 3 | `profile.name` | 文字列 | 必須、最小1文字、最大100文字 | 氏名 |
| 4 | `profile.kana` | 文字列 | 必須、最小1文字、最大100文字 | 氏名カナ |
| 5 | `profile.birthDate` | 文字列 | 必須、date | 生年月日（登録後変更不可） |
| 6 | `profile.phone` | 文字列 | 必須、最小1文字、最大32文字 | 電話番号 |
| 7 | `profile.address` | 文字列 | 必須、最小1文字、最大500文字 | 登録住所 |
| 8 | `profile.gender` | 文字列 / null | 任意、最大32文字 | 性別（未回答可） |

#### 本会員登録

| | 項目名 | 型 | 必須・書式 | 説明 |
| --- | --- | --- | --- | --- |
| 1 | `profile` | オブジェクト | 任意、最小1項目 | 会員プロフィール（権限のある場合） |
| 2 | `profile.name` | 文字列 | 任意、最小1文字、最大100文字 | 氏名 |
| 3 | `profile.kana` | 文字列 | 任意、最小1文字、最大100文字 | 氏名カナ |
| 4 | `profile.phone` | 文字列 | 任意、最小1文字、最大32文字 | 電話番号 |
| 5 | `profile.address` | 文字列 | 任意、最小1文字、最大500文字 | 登録住所 |
| 6 | `profile.gender` | 文字列 / null | 任意、最大32文字 | 性別（未回答可） |
| 7 | `consent` | オブジェクト | 任意、最小1項目 | 規約・販促同意（変更は販促同意だけ） |
| 8 | `consent.newsletter` | 真偽値 | 任意 | メルマガ受信同意 |
| 9 | `consent.directMail` | 真偽値 | 任意 | DM同意 |

#### 本会員昇格の例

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

#### 本会員登録の例

```json
{
  "profile": {
    "name": "山田 太郎",
    "kana": "ヤマダ タロウ",
    "phone": "09000000000",
    "address": "東京都千代田区丸の内1-1-1",
    "gender": null
  },
  "consent": {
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
| `200` | 更新済会員 |
| `401` | 認証不能またはトークン不正 |
| `403` | 権限不足、現在の資格なし、確認不足 |
| `404` | 本人未登録または開示不可の対象 |
| `409` | 状態・冪等キー競合、再送成功版からの変更、期限切れ記録または未完了取引 |
| `412` | 版不一致 |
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
