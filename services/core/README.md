# 基幹売上サービスの開発基盤

[設計書](../../docs/CORE_SALES_EVENTS.md) のうち #107 は独立した単体起動基盤のみを扱います。業務 Domain、業務テーブル、売上処理、Kafka、認証・認可、業務 HTTP API は含めません。#146、#155 の契約調整後に業務実装を進めます。

JDK 25、Python 3、Docker Compose v2、Bash、curl、OpenSSL を用意し、このディレクトリで実行します。

```bash
./mvnw -B -ntp clean verify
./smoke.sh
export DB_ADMIN_PASSWORD="$(openssl rand -hex 24)"
export CORE_PASSWORD="$(openssl rand -hex 24)"
docker compose up -d --wait
curl -fsS http://127.0.0.1:8086/actuator/health
docker compose down
```

専用 DB `core` と非 superuser ロール `core_app` を初期化し、Flyway は専用スキーマを作成します。Compose プロジェクト `retail-core` の独自ネットワークに閉じ、DB はホストに公開しません。アプリはローカル開発用のループバック 8086 にのみ公開し、ヘルスは状態だけを返します。既存ボリュームの再利用には初回と同じパスワードが必要です。パスワードは開発環境のシェルで管理し、リポジトリに保存しません。

smoke.sh は別の一時プロジェクト・動的ポートで初回適用履歴、専用ロールの権限、ポート公開範囲、アプリ再起動、DB停止時の503と回復を検証し、その試験ボリュームのみ片付けます。

[会員基盤と同じ検査手順](../member/README.md) で Harness 0.6.0 の全 Java 規約セット、ビルド、埋め込みSQL、マイグレーションを検査します。OpenAPI はサービス内の対象追加時に有効化されます。#68/#69 の例外は流用していません。Domain がないため規約検査でエラー等が出る可能性がありますが、未承認の規約除外は行わず、実測した結果を #107 の承認・修正候補として扱います。失敗時は合格扱いしません。

差分検査は完全な Git 履歴で以下を実行します。

```bash
./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.6.0:check-diff \
  -Dharness.repository="$(git rev-parse --show-toplevel)" \
  -Dharness.base="$(git rev-parse origin/main)" -Dharness.head="$(git rev-parse HEAD)"
```

共通CIの対象追加は別差分で調整します。対象追加と必要な承認・全ゲートの検証前に #107 を完了としません。


## 売上伝票の永続化（#111 第一段階）

V2は承認済みERDの売上・返品・受信記録・注文進捗の6表を定義します。受信処理・順序進捗の実装は#110、再投入監査は#114です。売上Repositoryは受信記録が既に同一業務TX内で登録されていることを前提とし、売上伝票と元明細・固定原価を追加のみで永続化します。明細順は業務契約にないため、保存結果・照会はともに明細ID昇順の復元Domainを返します。金融返品順序には明細IDや時刻を使いません。後続ApplicationServiceがREAD COMMITTEDの外側の`@Transactional`を所有し、Repositoryの書込はSpringの`@Transactional(propagation = MANDATORY)`で参加するだけです。返信やKafka offsetの確定はこのRepositoryの責務ではありません。返品RepositoryはSpringのMANDATORY書込メソッド内で元売上行をロックし、inbound_events.order_sequence順で既存返品を読み、Domainの累積制約を再検証します。現在の取込イベントが同じ注文の出荷イベントより後のReturnRefundedであること、前の返品イベントに対応する伝票が存在すること、既に後続返品が計上されていないことを確認します。元明細の固定原価・配賦・数量・損失はDomainで検証し、伝票と取込を一緒にロールバックします。注文進捗ロック、連続sequence・業務キー・同一payloadの判定および受信記録の登録は#110のApplicationServiceが同一TXで行います。

opt-in実DB試験は、新規の専有PostgreSQLクラスタ（loopbackの非5432ポート、core DB、非特権core_app、V1/V2適用済み）に限ります。実行前、所有プロセスとデータディレクトリを検証した同一セッションでcore.persistence_test_markerにランダムな64桁16進トークン1行を設定し、CORE_JDBC_TEST_URL、CORE_JDBC_TEST_USER、CORE_JDBC_TEST_PASSWORD、CORE_JDBC_TEST_MARKERをその試験プロセスだけに渡します。毎物理接続でDB・ロール・アドレス・ポート・スキーマ・マーカーを確認するため、マーカーのない接続は失敗します。既存DBに試験マーカーを作らないでください。実行は `./mvnw -B -ntp -Dtest=JdbcSaleDocumentRepositoryIntegrationTest,JdbcReturnDocumentRepositoryIntegrationTest test`。終了時は自分の試験プロセスとデータだけを片付けます。
