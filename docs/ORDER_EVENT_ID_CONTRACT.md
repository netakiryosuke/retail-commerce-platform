# #155 注文イベント・正本識別子と数値契約（設計レビュー候補）

[PO合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/155#issuecomment-8248974811) ／ [UUID方針](https://github.com/netakiryosuke/retail-commerce-platform/issues/155#issuecomment-8248962230) ／ [正本IDと新規採番](https://github.com/netakiryosuke/retail-commerce-platform/issues/155#issuecomment-8248952023) ／ [数値方針](https://github.com/netakiryosuke/retail-commerce-platform/issues/155#issuecomment-8249190216)・[PO合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/155#issuecomment-8249208447)

## 1. IDの区別

- 自社正本内部IDはPostgreSQLネイティブ `uuid`（ハイフンなし等の文字列ではなく16byteのUUID型）。API/JSON/Kafka key・正本ID項目は小文字16進・ハイフン付き標準36字。OpenAPI/JSON Schemaは `type:string, format:uuid, minLength:36, maxLength:36, pattern:^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`。formatを注釈扱いにするvalidatorでもpattern/長さを検証し、境界でUUID構文・型も検証する。大文字、32字、短縮、余白、別文字、型違い、長さ違いは補正せず拒否する。任意値のNULL条件は従来どおり。
- 新規に自社で採番する単独PKは原則UUIDv7。既存v4等の正本参照UUIDはそのまま（再発行・v7限定の入力制約なし）。参照元は正本基盤が発行したIDを保持し再採番しない。複合PK、既存の文字列業務キー、外部IDは一律UUIDへ置換しない。UUIDの大小やv7の時刻を注文sequence・認可に使わない。
- 正本UUID：eventId、memberId、orderId、checkoutId、pointReservationId、shipmentId、returnId、元出荷ID originalShipmentId、出荷明細ID lineId / originalLineId、商品マスタ skuId/commonCategoryId。ECの注文明細IDと出荷明細IDは別物。商品行は商品マスタの実SKU/共通分類UUID（未分類はマスタに登録された明示分類のUUID）を固定、送料行では既存のSKU/分類項目なし。Point/Coreの受信・参照列は同じ型、サービス間の物理FKは設けない。
- `cancellationId` は既存EC設計に独立取消エンティティ/正本PKがないため、現契約の不透明な取消業務操作識別子（1〜200字）を維持する。#106のEC Producerは既存取消操作の一意の識別子を永続化済み業務結果から取り、同一取消の再送・Outbox復旧で変えない。発行元と一意性・冪等性を#106実装前に確認し、既存設計の範囲を越える正本UUID化は別設計とする。本差分から新取消表/採番経路は追加しない。
- Keycloak issuer/sub、取組先/外部PSPの識別子、会員コード・注文番号・業務コード/JAN、businessKey/correlationId、failureId/actorRef/Idempotency-Key、earnRuleVersion等のコード/参照は既存型・長さ・照合を維持。会員の画面表示・スタッフ検索の `memberCode`（既存OpenAPIは `format:uuid`）は正本 `memberId` とは別の業務コードであり、本差分では既存format・照合を維持し、正本36字patternの追加対象外とする。退会の `Idempotency-Key` は例外的に会員設計で `requestId`（退会正本PK）を兼ねるため、同じ標準UUIDの表記制約を適用する。通常の操作キーは既存不透明契約のまま。EC/商品マスタの既存 `format:uuid` を持つ正本ID・参照のpath/query/schemaは同じ長さ・patternで揃える。外部チャネルの正本マッピングは別設計。基幹のSalesGroup.keyはDAY/MONTH/TAX_RATEの既存文字列を維持、SKU/CATEGORYの場合に限り標準UUID（従来の最大100字内）。
- Consumerは信頼済み送信元/topic、schemaと型・表記、Kafka keyとorderIdの一致を先に検証し、次に正本照合・既存不変条件を検証する。未知・不正な正本IDの架空生成、trim・大小文字変換・切り捨て・ハッシュによる代替IDは禁止。形式NGは既存隔離/DLT経路、正しい形式の未知対象は業務上の既存保留・隔離経路。不正eventIdのDLTはHTTP上null、元payload/offsetなど監査情報は不変。UUID型で比較する前のwire検証により表記揺れを同一ID再送として受理しない。

## 2. 既存v1例と正本共通fixture

[共有schema](events/order-event.v1.schema.json) / [fixture一覧](events/fixtures/README.md)。新規実装・配信前にv1を確定する設計候補。既に配信/保存された旧v1イベントや実データがある場合は変更前schema/fixturesとGit SHAを固定し、破壊的上書き・再採番・旧payloadのリプレイ改変をしない。v1のまま互換性を壊す運用はしない（配信済みなら新version/移行を別設計し、PO確認する）。旧4例はバイト列を `fixtures/legacy/` に保存、現UUID検証の負例。既存ルート4ファイルは同じ名前でUUID正例（元金額・ポイント・数量・ビジネス分岐不変）。新0pt例は独立注文。Consumerテストは対象ファイルを明示してlegacyの一括送信をしない。

共通結合seed（実PG・Kafkaテスト時、架空顧客・商品）：両Consumer/ECの同じ正本会員、予約80pt、SKU、会社共通分類、出荷時刻で有効な原価版をfixtureのUUIDと一致させる。予約checkoutId/memberId/reservedPointsはAcceptedと一致。SKU/分類のUUIDは既存マスタ参照として再利用。実UUIDの固定fixtureは採番テストではないため既存形式v4を許す。未分類は実マスタ分類IDで別テストし、架空のフォールバックIDは使わない。原価版fixtureは商品マスタの専用seedから参照し、イベント・EC公開レプリカには原価を含めない。0pt例は予約をseedしない。両Consumerを同じイベント順序・同じ元取引でテストし、取消分岐と出荷分岐を同時適用しない。

| 試験 | 基幹 / ポイントの受入 |
|---|---|
| Accepted→Shipped→ReturnRefunded、別分岐Accepted→Cancelled | 既存金額・税・元配賦・ポイント・順序。元saleLine/出荷/返品の実ID照合。取消は売上計上なし。 |
| 0pt Accepted→Shipped | 認証済みEC、正本会員、0pt・予約null、初回sequence=1。架空口座/予約の生成・EC逆GETなし。初回受信順序記録後に出荷のみ計上/付与。 |
| 後続欠番・遅延・未知ID | 未知注文の後続で進捗を生成せず保留。先行到達/遅延取消は既存業務照合。正しい形式の未知会員/原価SKU/元出荷や元行は既存不整合/保留経路。 |
| 表記揺れ・型・長さ | UUID 36字標準（既存v4、新v7を含む）を受理、35/37字・32字・大文字・空白・非hex・非文字列・NULを拒否。不透明業務キー1/200/201字、既存各上限±1と補助文字を試験。NULLは許可位置のみ。 |
| 冪等・順序 | 同eventId同payloadをno-op。同eventId異payload・別ID同業務キー不一致・同注文/sequence異内容は隔離。UUIDの大小と無関係にsequenceで適用。DLT再投入は元topic/key/payload不変。 |
| 原価参照 | 実SKU UUID＋出荷確定時刻で全SKUの原価版を取得し固定。未分類は実分類ID、欠損/不整合/非UUIDを成功扱いせず、通常売上API・ログへ原価を漏らさない。返品は元原価版・元配賦を参照。 |

## 3. 数値（PO合意）

JSON/API/eventの整数型、既存各符号・数量・税率・版・上限は維持。M=9,007,199,254,740,991（JavaScriptの正確な整数範囲）。単価×数量、元配賦、集計・累積、ポイント増減、Kafka offset等は内部で正確な整数として扱う（DB bigintの範囲を超える中間計算は任意精度または検知付き演算）。計算前後と永続化/公開境界で既存範囲と相関を確認し、許容域外の値を成功応答・Domain stateとして扱わない。浮動小数による丸め、切捨て、飽和、wraparound、桁あふれ時だけJSON文字列にすることは禁止（契約済みの税額・ポイント配賦における業務上の端数処理は不変）。

範囲超過したイベントの適用は元値不変の既存不正隔離（台帳/進捗/ポイント更新を成功扱いしない）。基幹HTTPのレポート集計・失敗イベントoffsetがMを超えた場合は[共通Problem Details契約](api/PROBLEM_DETAILS.md#numeric-range-exceeded)に従って明示失敗とし、ページの部分結果・0埋め・元値改変は不可。具体案は既存422とError.code=`NUMERIC_RANGE_EXCEEDED`（公開範囲制約であり、依存障害503とは区別する）。本ID・数値契約ではHTTPパス/応答形/状態コードの追加なし。HTTPエラーの共通表現は後続[#221のProblem Details契約](api/PROBLEM_DETAILS.md#numeric-range-exceeded)に従う（422とcodeの業務上の意味は維持）。このエラーコード名・422の割当は設計PRレビューで確認する。Kafka offsetそのものは内部で非負longとして保持し、公開不能でも元イベント処理・監査・再投入の照合を破壊しない。M−1/M/M+1、符号付き−M−1/−M/−M+1、積・和・DB上限のoverflow、既存税・配賦の端数、Kafka offset境界について単体/実PG/実Kafka受入を定義する。

## 4. 引継ぎ

#145/#146、#106/#110/#111/#86/#87/#91 の設計・実装受入へ反映。APIパス、フィールド名、業務判定、認可、再投入/静穏の境界は変更しない。実装、schema migration、既存データ操作、配信はこの設計候補に含めない。既存UUID/非UUID混在のデータ有無を実装前に確認し、非UUIDを無断変換しない。設計PRのPOレビューと独立レビュー、通常のCI/実装検証が後続ゲート。
