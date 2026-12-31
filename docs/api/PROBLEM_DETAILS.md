# Backend HTTP API error contract

[#221](https://github.com/netakiryosuke/retail-commerce-platform/issues/221) ／ [PO判断 #219](https://github.com/netakiryosuke/retail-commerce-platform/issues/219#issuecomment-8263239337) ／ [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457.html)

対象は会員・商品・在庫・EC・模擬PSP・ポイント・基幹のHTTP API。成功時のContent-Type、本文、HTTP status、業務ルール、認可、ヘッダーは変更しない。Kafkaイベント、CSV内の行単位検証結果等、HTTPエラー本文ではないデータには適用しない。BFFのブラウザ向けエラー形式は変更しない。

## HTTP応答

エラー本文にはSpring `ProblemDetail` / `ErrorResponse` の機構を用い、RFC 9457のJSON形式 `Content-Type: application/problem+json` で返す。認証フィルター・認可拒否・ControllerAdvice・フレームワークの入力/変換/依存障害の応答でも同じ契約を適用する。HTMLや独自JSON形式へ暗黙に切り替えない。RFC 9457自体は標準5メンバーすべての存在を必須にしていないが、本プロジェクトではPO判断（[#222](https://github.com/netakiryosuke/retail-commerce-platform/pull/222#discussion_r5112275178)）に基づき、`type` / `title` / `status` / `detail` / `instance` を全エラーで必須とする。

| フィールド | 型・必須 | 契約 |
| --- | --- | --- |
| `type` | URI（絶対URI）、必須 | 問題種別の安定した識別子。一般HTTP問題は `about:blank`、業務上固有の問題は下記レジストリのURIを使用。 |
| `title` | string、必須 | 種別の固定された短い安全な説明。一般HTTP問題では標準status phrase。発生ごとに入力を埋め込まない。 |
| `status` | integer、必須 | 実際のHTTP status（400–599）と一致。 |
| `detail` | string、必須（空文字不可） | 問題種別またはHTTP statusに対応する固定の安全な説明。発生ごとの入力値・PII・生例外を含めない。 |
| `instance` | URI、必須 | 発生ごとに新規生成するランダムなUUIDv4の不透明 `urn:uuid:<uuid>`（小文字、ハイフン付き）。元リクエストURL、query、path、ユーザー識別子、相関IDを流用しない。 |
| `code` | string、必須 | 既存の機械可読エラーコード。種類、長さ、業務上の意味、応答statusは維持。 |
| `correlationId` | string、必須 | 安全な相関ID。既存長さ・意味を維持し、未検証の入力値を反射しない。 |
| `fields` | array、任意（定義済み基盤のみ） | 既存のfield/codeと上限を維持。許可済み項目名・固定コードのみ。入力値は含めない。 |
| `shortages` | array、任意（EC/在庫） | 既存SKU・要求/可能数と上限を維持。認可された対象の不足情報だけ返す。 |

各基盤のOpenAPIの `Error` が具体的な拡張メンバー/長さ/上限の正本。生成側は既知の拡張に限定する（既存 `additionalProperties:false` は維持）。RFC 9457に従い受信側は未知の拡張を破棄して処理し、表示やログにそのまま渡さない。標準typeは種別判定の第一識別子、`code` は既存の業務互換キー。detail/titleをプログラムの分岐条件にしない。

HTTP statusと本文statusの不一致は生成側で契約違反。受信側はHTTP statusを基準とし、不一致/不正本文/未知type/codeを成功扱いしない。401では `WWW-Authenticate: Bearer` 等の正当なチャレンジを返す。既存/HTTP上必要な `Allow`、`Retry-After` 等は該当する応答から失わない。認証・PII関連等のキャッシュ禁止も維持する。

JSON例のinstanceは説明用の固定ダミー値であり、実装では毎回新規生成する。

### 一般HTTP問題（例：403）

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

## 既存業務問題typeレジストリ

下記の絶対URIは問題種別の識別子であり、実行時の外部通信先ではない。自動でdereferenceしない。専用の公開APIやDNSを新設しない。既存リポジトリの本設計書の固定アンカーを使い、コード・status・意味を追加/変更する場合は設計レビューにより定義する。既存コードを改名したり、未合意の新しい業務コードを作らない。

### Insufficient stock

- type: `https://github.com/netakiryosuke/retail-commerce-platform/blob/main/docs/api/PROBLEM_DETAILS.md#insufficient-stock`
- title: `Insufficient stock`
- status: 409、code: `INSUFFICIENT_STOCK`（既存EC/在庫契約）、既存 `shortages` の粒度・上限を維持。

```json
{
  "type": "https://github.com/netakiryosuke/retail-commerce-platform/blob/main/docs/api/PROBLEM_DETAILS.md#insufficient-stock",
  "title": "Insufficient stock",
  "status": 409,
  "detail": "The requested quantity is not available.",
  "instance": "urn:uuid:18bdaab1-e51a-4e4a-b1d0-95a3004a7b7e",
  "code": "INSUFFICIENT_STOCK",
  "correlationId": "example-001",
  "shortages": [
    {
      "skuId": "22222222-2222-4222-8222-222222222222",
      "requested": 2,
      "available": 1
    }
  ]
}
```

### Numeric range exceeded

- type: `https://github.com/netakiryosuke/retail-commerce-platform/blob/main/docs/api/PROBLEM_DETAILS.md#numeric-range-exceeded`
- title: `Numeric range exceeded`
- status: 422、code: `NUMERIC_RANGE_EXCEEDED`（[既存共通契約](../ORDER_EVENT_ID_CONTRACT.md)の基幹公開範囲超過）。部分結果や丸めに変更しない。
- detail: `The result exceeds the supported numeric range.`

## 機密情報の非露出

型・タイトル・詳細・コード・項目名は安全な固定定義から選ぶ。生例外、stack trace、SQL、IdP/PSPの応答、JWT・認可ヘッダー・Cookie・秘密鍵・PII・内部ホスト、URLのpath/query/fragmentに含まれる機微な値を本文やログへ出さない。特にSpring MVCがリクエストURIを既定instanceへ補う経路を検査し、必ず安全な発生IDを明示する。省略や自動補完に頼らない。リクエスト本文や無制限な入力を相関IDとして使用しない。404/403の既存対象秘匿とPII認可を維持する。ログへbodyをダンプしない。

## 移行と受入

- 設計承認後、各7基盤の実装IssueでControllerAdvice、Security entry point/access denied handler、その他の実装済みエラー経路を変更する。#215の会員本人照会はこの共通契約に準拠してからマージする。ProblemDetailのHarness例外で独自形式を延命しない。
- BFF/サービスのHTTPクライアントは上流 `application/problem+json`（charset等のパラメーターを許容）を読み取り、HTTP status、既知type/code、許可拡張の型を検査する。互換性が必要な移行期間に旧JSONを解釈するなら受信側だけの期限付き措置として別途設計し、バックエンドの旧形式を新契約として残さない。上流のdetail、instance、未知の拡張、内部URIをブラウザへ透過しない。BFFブラウザ向け形式・既存画面のエラー分岐を維持する。非JSON/不正本文/上流障害は安全な依存障害として扱う。自動再送は既存の冪等性規約に限定する。
- 全7基盤のOpenAPI lint、JSON例のschema/status/必要ヘッダー整合、変更前後の成功応答・status集合・既存拡張/制約の不変を確認。実装時は401/403/404/409/412/422/429/503等、各基盤で定義する実際のエラーをHTTP結合試験し、標準5メンバーの存在、本文status=HTTP status、固定detail、発生ごとに新規の不透明UUIDv4 instance、Content-Type、ヘッダー、PII非露出（URL、本文、ログ）、未知/不正上流応答、BFFブラウザ向け互換性を確認する。
