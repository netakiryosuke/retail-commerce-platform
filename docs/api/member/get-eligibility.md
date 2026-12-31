# 会員資格取得

| 項目 | 内容 |
| --- | --- |
| サブシステム | 会員基盤（member-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /member-eligibilities/{memberId}` |
| Audience | `member-internal` |
| 必要権限 | `ec.member.eligibility OR point.member.eligibility` |

## 概要

会員IDで識別される独立APIリソースMemberEligibilityの現在値。会員状態・退会調整・IdP有効/確認状態で会員資格を判定する。PROVISIONALは購入/付与可・利用不可、FULLは全可、退会中/退会済み/無効主体は全不可。未登録のIDは404、依存照合不能は503。EC/ポイントM2Mのみ、PIIなし。残高、商品、在庫による可否は各基盤の責務。資格状態をDBに重複保持しない。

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

なし

### 正常系 ResponseBody

| | 項目名 | 型 | 説明 |
| --- | --- | --- | --- |
| 1 | `memberId` | 文字列 | 会員ID、必須、uuid |
| 2 | `purchaseAllowed` | 真偽値 | 購入資格、必須 |
| 3 | `pointEarnAllowed` | 真偽値 | ポイント付与資格、必須 |
| 4 | `pointRedeemAllowed` | 真偽値 | ポイント利用資格、必須 |
| 5 | `memberVersion` | 整数 | 参照会員版、必須、0以上 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
| --- | --- |
| `200` | 会員の購入/ポイント付与/利用資格 |
| `401` | 認証不能またはトークン不正 |
| `403` | EC/ポイントの用途別機械権限なし |
| `404` | 指定会員IDが存在しない、または開示不可 |
| `422` | 入力/業務制約違反 |
| `429` | 過剰試行 |
| `503` | 依存サービス障害、結果照会必要 |

### 200 OK

```json
{
  "memberId": "22222222-2222-4222-8222-222222222222",
  "purchaseAllowed": true,
  "pointEarnAllowed": true,
  "pointRedeemAllowed": false,
  "memberVersion": 1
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
