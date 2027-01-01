# #110 基幹受信イベントの実装前判断（PO確認案・未承認）

対象は承認済み [#19](https://github.com/netakiryosuke/retail-commerce-platform/issues/19)・[#110](https://github.com/netakiryosuke/retail-commerce-platform/issues/110)・[#155](https://github.com/netakiryosuke/retail-commerce-platform/issues/155) の不足する実装前提3点。既存UC/署名、HTTP、イベントschema、ERD、業務順序・金額・原価は変えない。以下はまだ実装承認ではない。

## 1. 同一イベントの payload_hash（推奨：v1は受信した原本bytes）

**現行実装の事実**：ECの[OrderEventJsonEncoder](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/services/ec/src/main/java/com/netakiryosuke/ec/infrastructure/serialization/OrderEventJsonEncoder.java) はenvelopeをJSON化、[JdbcOrderEventRepository](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/services/ec/src/main/java/com/netakiryosuke/ec/infrastructure/repository/JdbcOrderEventRepository.java) はJSONB保存し同eventId/order/sequence/businessKey・JSONB同一をno-opにする。[OutboxDeliveryDao](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/services/ec/src/main/java/com/netakiryosuke/ec/infrastructure/dao/OutboxDeliveryDao.java) はclaim/reclaim時に `CAST(payload AS TEXT)` を返し、retryでpayloadを書き換えない。[OrderEventKafkaPublisher](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/services/ec/src/main/java/com/netakiryosuke/ec/infrastructure/publisher/OrderEventKafkaPublisher.java) はそのStringを注文IDキーで送信。[TypedOutboxIntegrationTest](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/services/ec/src/test/java/com/netakiryosuke/ec/infrastructure/integration/TypedOutboxIntegrationTest.java) のStringSerializer/Deserializer fixtureでは再claim/retryの文字列同一・実Kafka受信値との一致を検査する。通常の実行設定にserializerを結線したこととは区別する。

| 案 | 利点・制約 |
|---|---|
| **A（推奨）** v1 Kafka valueの受信原本bytes全体にSHA-256 | immutable再送・DLT原本保存に一致。JSONの空白、並び、エスケープ等も変われば別内容として隔離。JSONBの初回encoder出力やtyped再serializeではない。 |
| B バージョン固定のcanonical JSONをSHA-256 | 同値の異表現を許容できるが、数値/Unicode/重複キー/配列/optional null/時刻表記ルールを新規確定する必要。当面のimmutable wire契約に不要。 |

Aなら受信アダプタで原本value bytesを保持し、厳密UTF-8・JSONオブジェクト内の重複キー拒否・schema・canonical UUID・Kafka key＝orderId・送信経路を検証。SHA256(raw value bytes) の32byteが既存 `inbound_events.payload_hash`（envelope全体、topic/key/offset/replay headerは含めず別に検証）。ハッシュを外部入力として信用せず同一eventId/businessKey/orderSequence/hashを照合。同一内容だけno-op、別内容は不整合、欠番は保留。#19の恒久不正は即DLT、一時障害/先行欠番は有限backoff・上限後DLTを維持。業務TX commit後のみ元offsetを確定し、commit済みoffset未確定の再送は冪等no-op。DLTへ送る場合もpublish ackを確認してから元offsetを確定し、ack不明/不通時は元offsetを進めない。生JSON/PIIは台帳・ログへ追加しない。DLT再投入は原topic/key/value bytesを変更しない。

現在JSONB→textは**DB版間で同じ出力を保証する契約ではない**。v1実装前に固定UTF-8の実publisher→Kafka→consumer fixtureとSHA-256 hexをGitに固定し、retry/lease失効/DLT再投入でbytes/hash同一、内容/表記変更の拒否を検証。PG/serializer更新前にも既配信未完了分の互換を確認する。保持原本を変える必要がある場合は別設計・移行判断（無断canonical化/DDL追加なし）。

## 2. Consumer機械主体とMethod Security（候補：ローカルConsumer専用）

- #19の業務topic `retail.ec.order-events.v1`・group `core-sales-v1` と有限retry/専用DLTは維持。Kafkaのrecord source/header/キーは**認証情報ではない**。一般のConsumerRecordからproducerの認証principalを取得する前提にしない。broker認証/TLS・用途別ACL（EC publisherは当topic write、core consumerは当topic/group read・core DLTへのwriteのみ、運用replayは権限/監査付き別経路の専用principalに元DLTの必要なreadと元topicへの限定writeを付与し、元topic/key/valueの不変を強制）で送信経路を保護。
- [現local Kafka compose](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/infra/local/kafka/compose.yaml) は非公開ネットワークのPLAINTEXTで、認証済producerを保証していない。[AWS設計](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/docs/AWS_DEPLOYMENT.md) のTLS/用途別権限は後続実環境条件。推奨は本体実行をbroker認証/ACL確認済みに限定。合成・専有local試験のみ明示テスト用identity可（通常実行や共有環境に流用しない）。dev本体をPLAINTEXTのまま動かすなら限定例外を別途PO判断。
- 候補：認証済み接続/許可済みtopic・group・schema/keyなどを確認したConsumer入口だけが、**このサービス内部の機械主体**のAuthentication（例：`CoreOrderEventAuthentication`、専用authority候補 `CORE_ORDER_EVENT_APPLY`）を生成し、適用1件の間だけSecurityContextへ設定。finallyで消去/復元。型・authenticated・専用authority・用途をASのMethod Securityで検査し、未認証・staff/customer・他用途をTX前に拒否。具体名/実装方式はPO確認候補であり確定済みroleではない。イベントheaderからauthorityを組み立てない。
- **HTTP M2Mと分離**：`core-product-cost` / `product-internal` / `core.cost.read` は基幹→商品マスタUC31の外向き原価照会であり、受信売上UCに転用しない。

## 3. UUIDv7・Clock（推奨：既存会員方式を基幹にも）

[#155正本契約](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/docs/ORDER_EVENT_ID_CONTRACT.md) の既存正本UUIDはそのまま。新規基幹の伝票/明細単独PKに既承認済み会員先例の [uuid-creator 6.1.1](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/services/member/pom.xml#L14-L19)（`com.github.f4b6a3:uuid-creator`）と [UuidCreator.getTimeOrderedEpoch(Instant)](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/services/member/src/main/java/com/netakiryosuke/member/application/service/RegistrationService.java) を採用候補。自前v7生成なし、生成順/時刻を業務sequenceや認可に使わない。coreへの依存追加は実測Harness指紋を別途限定承認。

[会員Clock](https://github.com/netakiryosuke/retail-commerce-platform/blob/839517da122e12911d1e505729716a63ac1e48be/services/member/src/main/java/com/netakiryosuke/member/configuration/MemberClockConfiguration.java) と同様 `Clock.system(ZoneId.of("Asia/Tokyo"))` を注入。成功適用TXでサーバー時刻を一度確定する案（PGマイクロ秒精度）。業務日付は既存PostingTimeでEC確定 occurredAt のJST日付、計上/受信処理時刻と区別。テストClock固定、異常な時系列は補正せず既存Domain境界で拒否。

**承認後の順序**：固定wire/hash fixture・broker/内部認可境界・UUID依存の測定/限定承認 → 注文進捗/受信記録のDomain/Repository → SalesApplicationService UC11/12、UC01/02（進捗ロック・元売上行ロック・Domain検証・台帳/受信/進捗同一TX） → Kafka adapter/DLT/実PG/Kafka認可。欠番/同ID別内容/重複JSONキー拒否/commit後offset未確定の再送/DLT publish ack不明時offset未確定/専用replay経路の拒否・許可、originalShipmentId/原価/累積制約、未認証・他機械/staff、Context漏れ、固定Clock/v7を試験。API公開は別。

**PO判断依頼**：Aの厳密bytes同一性、Consumer内部専用identity＋broker認証/ACL（local合成試験限定例外の範囲）、基幹UUID Creator/Clockの3点がよいか。
