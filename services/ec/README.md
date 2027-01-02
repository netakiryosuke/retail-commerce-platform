# EC バックエンドの開発基盤

[設計書](../../docs/PRODUCT_PRICE_TAX_INVENTORY.md) のうち #48 は単体起動までを扱います。業務注文テーブル・業務 API・他サービス実運用接続はありません。

JDK 25、Python 3、Docker Compose v2、Bash、curl、OpenSSL を用意し、このディレクトリで実行します。

```bash
./mvnw -B -ntp clean verify
./smoke.sh
export DB_ADMIN_PASSWORD="$(openssl rand -hex 24)"
export EC_PASSWORD="$(openssl rand -hex 24)"
docker compose up -d --wait
curl -fsS http://127.0.0.1:8082/actuator/health
docker compose down
```

DB はホストに公開しません。専用 DB `ec` とロール `ec_app` を初期化し、Flyway が専用スキーマを作成します。既存ボリュームの再利用には初回と同じパスワードが必要です。ヘルスはループバック限定で状態のみを返します。smoke.sh は別の一時環境で適用履歴・権限・再起動・非公開範囲を確認し、試験用ボリュームを片付けます。

[会員基盤と同じ検査手順](../member/README.md)で Harness 0.7.0 の全 Java 規約セット、ビルド、埋め込み SQL、マイグレーションを検査します。OpenAPI は対象追加時に有効化されます。

[一時除外 #68](https://github.com/netakiryosuke/retail-commerce-platform/issues/68) の `layered.domain-dependency` は本差分の最初の実Domainイベント・portと同時に削除する。実際の Domain が検出されること、一時コピーで Domain から Infrastructure への依存が FAIL になること、元のコードで全規約の検査が通ることを実測してからマージする。

差分検査は完全な Git 履歴で以下を実行します。

```bash
./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.7.0:check-diff \
  -Dharness.repository="$(git rev-parse --show-toplevel)" \
  -Dharness.base="$(git rev-parse origin/main)" -Dharness.head="$(git rev-parse HEAD)"
```

## #106 Outbox の業務接続候補（未起動）

`domain.event.OrderEvent` は確定済み業務事実を表すDomainイベントであり、共有v1の許可項目・局所制約と相関不変条件を型付きで保持する。注文集約そのものではない。注文・会員・出荷等の正本UUID参照、新規v7 eventId、UTC時刻、安全整数、合計・送料・ポイント・文字境界を照合する。新規EC発行の業務キーは成立・取消ではorderId、出荷ではshipmentId、金融返品ではreturnIdから生成する。既存wireの不透明キー契約・fixtureは変更しない。取消のcancellationId・correlationId・eventIdは永続化済みの正本操作から受け取り、配信回復では生成しない。名称はマスタの確定値、相関IDや操作識別子は非PIIの元システム値とする。配送先/顧客名/原価/PAN/CVC等の任意JSONフィールドを受け付けない。

Domainの `domain.repository.OrderEventRepository` のJDBC実装はEC書込TXを必須とし、実注文行を排他・会員照合して後続順序と元出荷参照を検証する。`save(OrderEvent): OrderEvent` は insert-onlyで既存イベントを更新しない。新規保存と同じ確定eventId・業務キー・sequence・JSONの完全重複の場合だけ同じ意味のイベントを返し、内容不一致は失敗する。配信コードは短いREQUIRES_NEW TXで処理権を発行、設定topic/注文IDキーでACKを待ち、現在の処理権でのみ送信済みに更新する。異常時は同じ保存済みJSONを再送し、先行未送信を追い越さない。DB配信操作は `infrastructure.dao.OutboxDeliveryDao`、書込Repositoryは `infrastructure.repository`、送信・ジョブ・JSON変換は `infrastructure.publisher` / `infrastructure.job` / `infrastructure.serialization` に分ける。送信はSpring KafkaOperationsを直接用い、型付き設定 `ec.outbox.topic` / `ec.outbox.ack-timeout`（application.ymlの既定は `retail.ec.order-events.v1` / 40秒、正の待機時間かつ120秒の処理権未満）とoffset確認を適用する。結果不明/割込み/失敗を成功としない。

**この候補では実運用のKafkaTemplate/配信Bean・定期処理・本番migrationを登録していない。** #76の実注文表 `ec.ec_orders(id UUID PK)` が作られてから、その表と同時か後の番号のFlyway migrationに `ec.outbox_events(order_id UUID NOT NULL REFERENCES ec.ec_orders(id))` を追加する。隔離検証枝 `wip/dot-106-ec-outbox` の候補SQLの列・CHECK・UNIQUE・索引を再利用し、FKと正本の実テーブルを同時に検証する。既存のV1を書き換えず、確定migrationをPOMの既存Harness検査対象へ登録し、smokeで適用履歴とスキーマを確認する。この物理整備は#76の注文成立TXで必要だが、現在の#106設計・配信部品を#76に依存させない。

#76以降の業務PRで、元注文ロック・会員/操作/金額/版/元明細の正本照合・認可・監査、安定したcancel操作IDとイベント採番を実装し、注文成立/取消/出荷/金融返品の元業務確定と必ず同一TXで `save` すること。回復ジョブは注文側の確定済み結果を再使用し、旧注文状態や返品配賦の検証なしにこのポート単独で業務確定を行わない。禁止データを自由文字列へ混入させないことも呼出元の正本参照と検査で保証する。

Spring KafkaはBoot管理の `org.springframework.kafka:spring-kafka` を候補とし、スターターによる自動配線を追加しない。Kafka clientは同ライブラリのcompile依存から取得する。新規POM差分の実測指紋は別途承認が必要。実運用Beanは既存隔離検証のProducer設定（acks=all・idempotence・max.block.ms=10秒・delivery.timeout.ms=30秒）を元に、専用KafkaTemplateでデフォルトの生レコードを出し得るLoggingProducerListenerを無効化し、Spring Kafka/Kafka clientのDEBUG/TRACE等の生レコード出力を許可しない設定と試験を先に行う。DB claim/ack/retryのSpring TXプロキシを明示設定し、実際の非公開Kafka接続・認可と実DB/Kafka試験を通すまではワーカーを有効化しない。#106単体の候補をもって業務発行・外部キーの受入を完了とはしない。

### 型付き実装の隔離検証（#106候補）

本差分のテストは実際の `OrderEventRepository`、`JdbcOrderEventRepository`、`OutboxDeliveryDao`、`OrderEventKafkaPublisher`、`OutboxDeliveryJob` を専用のSpring TXプロキシで使用する。test resourceにだけ最小の `ec_orders(id,member_id)` と外部キー付きOutboxを準備する。#76の業務表・業務TX、実認可/監査、元集約・返金配賦の実照合を代替しない。

1. Java 25 + Maven wrapperで `./mvnw -B -ntp clean verify` と既存 `./smoke.sh` を実行。共有v1正例6件に対し実エンコーダでwireの全項目を比較し、新規v7・既存v4参照、Unicode 200 codepoints、点数/金額境界を検査する。本番Outboxのmigrationは引き続き未登録。
2. 完全履歴のCI環境で、既存check-diffコマンドを候補の実HEADとmainのmerge-baseで実行する。追加提案はDomain検証用のBoot管理Validation starter、Boot管理Spring Kafka（テスト専用Kafka clientの直接依存を置換）、独立fixture SQL検査execution、#68の一時除外削除。fingerprintを取得し、必要なPO承認まで台帳・本番依存を変更しない。
3. `bash outbox-validation.sh` を同じJDK25/Docker実行環境で実行し、専用loopback PostgreSQLとKafkaコンテナに対して実際の型付き書込/並行処理/ACK喪失・再送/独立group offsetを確認する。環境変数だけで通常のアプリに入り込まない。テスト用のDB識別子とKafka cluster IDを照合してから移行・送信する。専用DBのwrong marker時はmigration履歴が作られないことを確認する。
4. 実結合試験は専用の実KafkaTemplate/DefaultKafkaProducerFactoryを使用し、ACK待機上限・offset・idempotence・acks=allを検証する。デフォルトのLoggingProducerListenerを無効化し、専用producerを必ず解放する。Spring Kafkaの本番スコープ依存追加は別の正確なPOM差分/fingerprintの承認対象。実用Beanは#76の正本スキーマと必要認可・業務TXが整うまで有効にしない。#106の検証は候補のCIで明示実行し、既存CI定義の変更は別承認とする。

### Dockerなしの使い捨てfixture（Dot Cloud、#205）

これは上記3の実PostgreSQL/Kafka結合試験をローカルで再現する補助であり、Compose/既存CI/Harnessの代替ではない。#205で承認された [検証ツール](https://github.com/netakiryosuke/retail-commerce-platform/blob/9f1f4525b6af72133a0eb0fc029e50464af2ea07/infra/local/validation/README.md) を**信頼済みのmain checkout**から復元・検証する。本番・共有環境、他のサービスが同居する環境では実行しない。非rootで、本人が管理する安全なHOMEと私有Maven cacheを使用する。

```bash
# trusted_main: #205がマージされたmainの専用checkout、tool_cache/maven_cache: 私有絶対パス
bash "$trusted_main/infra/local/validation/bootstrap.sh" "$tool_cache"
source "$tool_cache/retail-validation-v1/release/tools/env.sh"
cd /path/to/verified-outbox-candidate/services/ec
# 通常の依存取得・単体試験は既存コマンドと#205 helperで先に実施する。
bash "$trusted_main/infra/local/validation/maven-local.sh" "$maven_cache" -B -ntp test
# 必要時は#205記載の宣言済みMockito startup agentを明示する。試験skipは行わない。
bash outbox-validation-local.sh "$trusted_main/infra/local/validation/maven-local.sh" "$maven_cache"
```

専用のランダムな3ポート、PG SCRAM資格情報・fixture marker、Kafka KRaft cluster IDを生成し、ループバック限定で自分の子プロセスだけを起動する。DB作成・marker挿入の各psql接続で実data directory・認証主体・DB名・listen先を照合し、Kafkaは実cluster IDをtopic作成直前にも確認する。Java結合試験のDataSourceは各物理接続ごとに読み取り専用TXでDB名・session/current user・server address/port・current schema・marker表の所有者・必要時data directory・一回限りのmarkerを照合し、一致後だけFlyway/JdbcClientに接続を渡す。Kafkaも実cluster IDを照合してから配信する。Docker版では専用コンテナIDから得た内部addressと固定PGDATAを照合対象にする。port競合・identity不一致・readiness timeoutは失敗として中止し、既存serviceを停止しない。Mavenは明示したツール・private HOME・fixture設定だけを継承するclean envとofflineの既存宣言依存で指定2テストを実行する。実行後は親PID・開始時刻・専用process groupを再照合して停止を有限時間待つ。Kafkaの強制停止も同一groupを再確認した場合だけ、PostgreSQLは別groupの子を残し得る強制停止を行わない。停止を確認できない場合は該当dataを残して失敗とし、他processを止めない。私有HOMEに今回の合成試験ログを残す。資格情報・markerをログ/コマンド出力に表示しない。Docker/Compose試験、TLS/ACL、実注文業務TXや本番認可を実施したとは扱わない。

## #271 カート永続化の内部前提

[EC物理設計](../../docs/EC_DATA_MODEL.md)の carts/cart_items/cart_claims を本番V2で追加する。適用済V1は不変。Cart/CartClaimの既存Domainを返す読取Repositoryのみを用意し、親と明細は単一SELECTから復元する。数量・版は安全整数範囲、状態・ハッシュと鍵版の物理型は承認済み範囲、PK/FK/UKを適用。明細数・明細版と親版はDomainで検証する。ハッシュの失効後保持・再送・再発行・鍵運用、所有者照合・排他・冪等・書込、公開AS/HTTP、#31/#54依存は後続の#72。DB制約で未承認の保持期限を固定しない。所有証明と作成/更新時刻は照会Domainに複製しない。

既存のOutbox専用試験SQLは内容を変えずにtest resourceの `V900000__outbox_fixture.sql` として保持する。使い捨ての隔離DBでは通常の本番migration（現在はV1のschema、V2のcart、V3のmember trade gate）を適用した後、試験専用のV900000を適用する。V900000は通常の本番migration番号と衝突しないよう試験専用に予約し、本番migrationには登録しない。後続の本番migrationは通常の連番で追加する。#76の実注文/Outboxテーブルを本番migrationで追加する際は、同じ変更でこの試験専用migrationとそのHarness登録を廃止し、既存Outbox試験を実テーブルへ移行する。それまではfixtureを正本とみなさない。

smoke.shは128bit乱数projectと実名/所有ラベルを照合し、破棄前にも確認する。専用Compose DBの所有container/volume/network、role/schema、Flyway履歴、実IPv4/port、空のカート表を同一psql接続で確認して試験専用markerを設定する。SQL試験は同一接続でmarkerを再確認しrollback、Linux GitHub ActionsのJDBC試験は各物理接続の同一性を確認してから利用する。DBのホスト公開は行わず、既存DB/volume・他サービスの資格情報を使わない。既存Outboxの専用fixture及びguardは別に維持する。
