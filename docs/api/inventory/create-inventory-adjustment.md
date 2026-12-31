# 入荷・在庫調整

| 項目 | 内容 |
|---|---|
| サブシステム | 在庫基盤（inventory-service） |
| サービスタイプ | API |
| 実装タイプ | Spring Boot |
| ステータス | 設計レビュー候補（未実装） |
| エンドポイント | `POST /inventory-adjustments` |
| Audience | `inventory-api` |
| 必要権限 | `inventory.adjust` |

## 概要

スタッフMFA、引当済を下回る減数拒否。

## リクエスト

### RequestHeader

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| Authorization | 文字列 | 必須、Bearer token | 用途別検証済みトークン |
| Idempotency-Key | 文字列 | 必須、16〜128文字 | 同一主体・操作、別入力409 |
| Content-Type | 文字列 | 必須、application/json | 形式 |

### PathParameters

なし

### QueryParameters

なし

### RequestBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `skuId` | 文字列 | 必須、uuid | 対象SKU ID |
| `delta` | 整数 | 必須、-9007199254740991〜9007199254740991、0以外 | 増減数、入荷は正 |
| `kind` | 文字列 | 必須、`RECEIPT` / `CORRECTION` | 調整種別 |
| `reasonCode` | 文字列 | 必須、1〜128 Unicodeコードポイント | 運用理由コード |

#### リクエスト例

```json
{
  "skuId": "11111111-1111-4111-8111-111111111111",
  "delta": 5,
  "kind": "RECEIPT",
  "reasonCode": "RECEIVING"
}
```

## レスポンス

### 正常系 ResponseHeader

| 項目名 | 型 | 説明 |
|---|---|---|
| Location | 文字列 | 作成リソースURI、必須 |

### 正常系 ResponseBody

| 項目名 | 型 | 必須・書式 | 説明 |
|---|---|---|---|
| `id` | 文字列 | 必須、uuid | 調整ID |
| `skuId` | 文字列 | 必須、uuid | 対象SKU ID |
| `delta` | 整数 | 必須、-9007199254740991〜9007199254740991、0以外 | 増減数 |
| `kind` | 文字列 | 必須、`RECEIPT` / `CORRECTION` | 調整種別 |
| `reasonCode` | 文字列 | 必須、1〜128 Unicodeコードポイント | 運用理由コード |
| `resultingOnHand` | 整数 | 必須、0〜9007199254740991 | 調整後実在庫 |
| `actorRef` | 文字列 | 必須、1〜128 Unicodeコードポイント | 操作者内部参照 |
| `occurredAt` | 文字列 | 必須、date-time | 確定時刻 |

### レスポンスステータス

| HTTPステータス | 発生条件 |
|---|---|
| 201 | 作成 |
| 400 | 形式不正 |
| 401 | 認証不能 |
| 403 | 用途・権限・対象不許可 |
| 404 | 対象なし |
| 409 | 状態・不足・冪等競合 |
| 422 | 業務入力不正 |
| 503 | 依存障害・結果不明 |

### 201 正常例

```json
{
  "id": "22222222-2222-4222-8222-222222222222",
  "skuId": "11111111-1111-4111-8111-111111111111",
  "delta": 5,
  "kind": "RECEIPT",
  "reasonCode": "RECEIVING",
  "resultingOnHand": 10,
  "actorRef": "staff-operator-ref",
  "occurredAt": "2026-12-30T10:00:00Z"
}
```

### エラー例

Content-Type: `application/problem+json`（[共通エラー契約](../PROBLEM_DETAILS.md)）

```json
{
  "type": "about:blank",
  "title": "Forbidden",
  "status": 403,
  "detail": "The requested operation is not permitted.",
  "instance": "urn:uuid:18bdaab1-e51a-4e4a-b1d0-95a3004a7b7e",
  "code": "FORBIDDEN",
  "correlationId": "example-001"
}
```

[OpenAPI](../inventory.openapi.json) ／ [API一覧](README.md) ／ [詳細設計](../../INVENTORY_API_ERD_USECASES.md)
