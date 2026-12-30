# ポイント予約・解放判断照会

| 項目 | 内容 |
|---|---|
| サブシステム | ECバック（ec-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `GET /checkouts/{checkoutId}/payment-attempts/{attemptId}/point-reservation-context` |
| Audience | `ec-api` |
| 必要権限 | `point.ec.reservation.read`（ポイント基盤専用M2M） |
| UC | 69 |

## 概要

ポイント予約・解放前にECの正本を確認する。対象CheckoutとAttemptの所属、受付、固定ポイント、正規予約/注文ID及び不可逆決定を同一整合読み取りで返す。顧客・スタッフ資格不可、GETに副作用なし。配送・支払PIIなし。新規予約はACTIVEかつRESERVATION_ALLOWED、未成立補償はNON_ACCEPTANCE_DECIDED、注文取消解放はORDER_CANCELLATION_DECIDEDかつ正規orderId一致のみ。会員・試行・固定pt・既知の予約IDを照合。照会失敗/不一致時は拒否。詳細・再試行は[データモデル](../../EC_DATA_MODEL.md)。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | ポイント基盤Client Credentials |

### PathParameters

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `checkoutId` | 文字列 | 必須、uuid | Checkout ID |
| `attemptId` | 文字列 | 必須、uuid | 決済試行ID |

### QueryParameters

なし

### RequestBody

なし

## レスポンス

### 正常系 ResponseHeader

なし

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `checkoutId` | 文字列 | 必須、uuid | 対象Checkout ID |
| `attemptId` | 文字列 | 必須、uuid | 対象決済試行ID |
| `memberId` | 文字列 | 必須、uuid | 受付所有会員ID |
| `admissionState` | 文字列 | 必須、ACTIVE / ORDER_ACTIVE / COMPENSATING / CLOSED | 購入受付状態 |
| `usedPoints` | 整数 | 必須、最小0 | 試行固定使用ポイント |
| `pointReservationId` | 文字列 / null | 必須、uuidまたはnull | 確定済み予約ID（不明/未取得はnull） |
| `orderId` | 文字列 / null | 必須、uuidまたはnull | 成立済み注文ID（候補IDは返さない） |
| `pointReservationDecision` | 文字列 | 必須、NOT_REQUIRED / RESERVATION_ALLOWED / NON_ACCEPTANCE_DECIDED / ORDER_ACCEPTED / ORDER_CANCELLATION_DECIDED | 永続化された同一試行の予約・解除判断、非成立/取消決定は不可逆 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 200 | 成功 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限不許可 |
| 404 | 対象なし・所属不一致 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 200 正常例

```json
{
  "checkoutId": "33333333-3333-4333-8333-333333333333",
  "attemptId": "44444444-4444-4444-8444-444444444444",
  "memberId": "55555555-5555-4555-8555-555555555555",
  "admissionState": "COMPENSATING",
  "usedPoints": 100,
  "pointReservationId": "66666666-6666-4666-8666-666666666666",
  "orderId": null,
  "pointReservationDecision": "NON_ACCEPTANCE_DECIDED"
}
```

[OpenAPI](../ec.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../EC_API_ERD_USECASES.md)
