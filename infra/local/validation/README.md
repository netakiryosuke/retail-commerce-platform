# Dot Cloud / Debian 13 ローカル検証ツール

Dotの一時実行環境が再作成された際に、開発用ツールだけを利用者権限で再展開するための補助。対象は **Debian 13 / x86_64、非root**。Docker Compose、CI、AWS、実データ環境を置き換えるものではない。既存の `./smoke.sh`、Harness、差分検査、独立レビュー、CIの品質ゲートは変更しない。

## 再展開

作業ディレクトリと別の、利用者が書込を許可したキャッシュを指定する。ダウンロード・展開で数GB程度を使用する。

```bash
bash infra/local/validation/bootstrap.sh "$HOME/retail-validation-cache"
source "$HOME/retail-validation-cache/retail-validation-v1/release/tools/env.sh"

java -version
mvn --version
node --version
LD_LIBRARY_PATH="$RETAIL_PG_LIB" "$RETAIL_PG_BIN/postgres" --version
"$RETAIL_KAFKA_HOME/bin/kafka-topics.sh" --version
"$RETAIL_KEYCLOAK_HOME/bin/kc.sh" --version
"$RETAIL_CHROMIUM_HEADLESS_SHELL" --version
```

- 前提: Bash、curl、GNU coreutils、findutils、tar/xz/gzip、unzip、dpkg-deb、flock、Python 3、既存OS共有ライブラリ。apt install、root、daemon、システム設定変更は行わない。
- 固定版の公式配布URLとSHA-256/512は [bootstrap.sh](bootstrap.sh) の `sources.tsv` 定義にある。Temurin 25.0.5.1+2、Maven 3.10.3、Node 26.15.1、Keycloak 26.8.4、Kafka 4.2.2、PostgreSQL 17.12（Debian 13）、Chromium headless shell 156.0.8078.79を展開する。Kafka SHA-512は[Apache公式チェックサム](https://archive.apache.org/dist/kafka/4.2.2/kafka_2.13-4.2.2.tgz.sha512)の固定値。Debianのarchive入替等で固定版が取得不能になった場合は無断で別版に切り替えない。
- TLS検証付きHTTPSで一時ファイルへダウンロードし、digestが一致した場合だけキャッシュに移す。途中失敗時は自分の作業用一時ディレクトリだけを片付ける。既存ダウンロードのchecksum不一致は上書き・削除せず停止する。
- キャッシュとメタデータは所有者専用（ディレクトリ0700、通常ファイル0600、単一リンク）に限定し、作成前から祖先がroot/本人所有の実ディレクトリでgroup/other writableでないことを確認する。例外はroot所有sticky /tmp直下の本人専用0700ディレクトリだけ。symlinkを含む祖先・親移動・特殊ファイル・予期しないメタデータを拒絶する。検証時は同一ユーザーの信頼済みcheckout・私有環境を使用し、親ディレクトリやキャッシュを並行して変更しない。展開・起動バージョン確認・manifest生成が済んだreleaseだけを同じfilesystem内で原子的にrenameする。
- 再実行時も固定アーカイブのdigestを確認し、新しい私有stagingへ別途展開して独立の期待manifestを生成する。各ツールのversion確認は新しい私有HOME/作業ディレクトリと固定ツール/System PATH・JAVA_HOMEで実行し、呼出元のJVM/Maven/Nodeオプション・rcを引き継がない。保存済みreceiptを権威として信頼せず、期待manifestとキャッシュの全ファイルdigest/一覧/ファイル・ディレクトリmode/シンボリックリンク先/内部hardlink構造を一致確認した後に初めてキャッシュ内env.shや実行ファイルを使用する。このためキャッシュ再使用でも再展開分のCPU/一時ディスクが必要だが、正常な既存アーカイブは再ダウンロードしない。以前の候補版receipt・途中状態・内容変更済みreleaseはそのまま残し、別キャッシュを指定する。強制上書きはない。
- `release/tools` は固定版の展開物なので、実DB、Kafka log、Keycloak data、ブラウザprofile、Maven repositoryは別の使い捨てディレクトリに置く。Keycloakは起動時に展開物を更新する可能性があるため、起動用のコピーを作る。
- この環境が再初期化されると利用者キャッシュも失われる場合がある。bootstrapを再実行すれば固定版に復旧できるが、消失したテストログや実行結果を復元したとは扱わない。

## Maven と環境の HTTPS proxy

信頼済みcheckoutで、他の利用者が書込めない所有者専用のMavenキャッシュ（ルート/repositoryは0700）を指定し、対象サービスのディレクトリで既存の検証を実行する。共有・他者所有・symlink・hardlink・特殊ファイルのある依存キャッシュ、およびMaven cache/settingsの上書き指定は拒否する。キャッシュ祖先も上記同様に検査する。この補助は既知の通常検証/テスト/Harness goal・安全な限定property・固定Mockito agentに引数を限定する。SQL資源の個別検査は既存POMのexecution IDに対応する `check-resources@migrations` に限り、裸のcheck-resourcesは認めない。OpenAPIのSpectralは既存CIが `@stoplight/spectral-cli@6.17.1` を `--ignore-scripts` 付きで固定取得する（.github/workflows/member.yml）。任意package.jsonを実行入口にできる `harness.spectralPackage` の上書きはこの補助では許可せず、OpenAPI検査が必要ならこの既存CIを用いる。この補助は任意のJVMやtransport設定を引き継がない。MAVEN_ARGS、MAVEN_OPTS、JAVA_TOOL_OPTIONS、JDK_JAVA_OPTIONS、_JAVA_OPTIONS等を除外し、既存サービスの.mvn/maven.configにある--ignore-transitive-repositoriesのみ許可する。Gitの完全なcheckout、base/head SHAがない場合はcheck-diffを成功扱いにしない。

```bash
repo_root="$(git rev-parse --show-toplevel)"
cd "$repo_root/services/ec"
bash "$repo_root/infra/local/validation/maven-local.sh" "$HOME/retail-maven-cache" -B -ntp clean verify
```

Dotの既存HTTPS proxyは呼出ごとにportが変わることがある。`maven-local.sh` は同じinvocationの `HTTPS_PROXY` / `https_proxy` から認証情報を含まない一時Maven settingsを生成し、終了時に削除する。補助スクリプト自体はproxy URLや実際のhost/portを表示しない（Mavenの接続エラーの診断にはhost/portが出ることがある）。この補助で実測したのはHTTPS宛てのHTTP CONNECT proxy（HTTPS_PROXYの値がhttp://host:port）だけ。https:// proxy自体や認証情報付きproxyは未検証のため受け付けず、別の認可済み設定を用いる。OS導入済みの `/etc/ssl/certs/java/cacerts` をMaven JVMから参照し、TLSの証明書検証は維持する。利用可能な認可済みproxyまたはtruststoreがない場合はCIへ引き継ぎ、TLS無効化や別経路での回避は行わない。

Mockitoの動的attachがDot上で失敗する場合のみ、**そのプロジェクトの宣言済みMockito JAR** の `Premain-Class` を確認して、ローカルSurefire起動時に明示的にagentを指定する。（例: 実測したMockito 5.24.0。バージョンを無断変更しない。）

```bash
mockito_jar="$HOME/retail-maven-cache/repository/org/mockito/mockito-core/5.24.0/mockito-core-5.24.0.jar"
unzip -p "$mockito_jar" META-INF/MANIFEST.MF | grep '^Premain-Class: org.mockito.internal.PremainAttach'
bash "$repo_root/infra/local/validation/maven-local.sh" "$HOME/retail-maven-cache" \
  -B -ntp "-DargLine=-javaagent:$mockito_jar" clean verify
```

動的attachを許可するシステム設定の変更、テストのskip、POMの無断変更はしない。このローカル起動時オプションを使用した検証と既存CIコマンドのままの検証は区別して報告する。

## PostgreSQL・Kafka の使い捨てfixture

展開ツールの使用例。プロジェクトの各テストが期待する契約・DB名・marker等は該当テストの手順に従う。下記例は本番や共有DBに接続せず、Composeによる検証を実施したとは扱わない。

同じBashで、自分だけが管理する隔離ローカル実行環境に限り実行する。共有デモ・実データ・他者のserviceが動く環境では使用しない。3つの未使用loopbackポート候補を取得し、listen前の競合がある場合は起動失敗として中止する。既存プロセスを停止してポートを空けない。PostgreSQLは生成した認証情報を用いる同一psql接続内の条件式が一致した場合だけDBを作成する。KafkaのCLIは別接続を使うため、専用環境の所有と直前のcluster ID再確認を両方必須とする。

```bash
set -euo pipefail
umask 077
fixture="$(realpath "$(mktemp -d)")"
pg_pid=''
kafka_pid=''
cleanup() {
  if [[ -n "$kafka_pid" ]] && jobs -pr | grep -Fxq "$kafka_pid"; then
    kill -TERM "$kafka_pid" || true
    wait "$kafka_pid" || true
  fi
  if [[ -n "$pg_pid" ]] && jobs -pr | grep -Fxq "$pg_pid"; then
    kill -TERM "$pg_pid" || true
    wait "$pg_pid" || true
  fi
  rm -f -- "$fixture/pg-password"
  # fixture内の実データは合成試験データのみ。ログを確認してからこの一時ディレクトリを削除する。
  printf 'fixture: %s\n' "$fixture"
}
trap cleanup EXIT
read -r pg_port kafka_port controller_port < <(python3 - <<'PY'
import socket
listeners = []
for _ in range(3):
    listener = socket.socket()
    listener.bind(("127.0.0.1", 0))
    listeners.append(listener)
print(*(listener.getsockname()[1] for listener in listeners))
for listener in listeners:
    listener.close()
PY
)
fixture_password="$(openssl rand -hex 24)"
printf '%s\n' "$fixture_password" > "$fixture/pg-password"
LD_LIBRARY_PATH="$RETAIL_PG_LIB" "$RETAIL_PG_BIN/initdb" \
  -L "$RETAIL_PG_SHARE" -D "$fixture/pgdata" -U ec_outbox_fixture \
  --pwfile="$fixture/pg-password" --auth-host=scram-sha-256 --auth-local=trust \
  --no-locale --encoding=UTF8

# AF_UNIXを要求しないTCP loopback限定。共有DBやシステムのPostgreSQLを起動しない。
LD_LIBRARY_PATH="$RETAIL_PG_LIB" "$RETAIL_PG_BIN/postgres" \
  -D "$fixture/pgdata" -h 127.0.0.1 -p "$pg_port" -k '' > "$fixture/postgres.log" 2>&1 &
pg_pid=$!
pg_ready=false
for attempt in {1..60}; do
  jobs -pr | grep -Fxq "$pg_pid" || { echo 'own PostgreSQL stopped' >&2; exit 1; }
  if env -i PATH="$PATH" LD_LIBRARY_PATH="$RETAIL_PG_LIB" "$RETAIL_PG_BIN/pg_isready" \
      -h 127.0.0.1 -p "$pg_port" -U ec_outbox_fixture -d postgres; then pg_ready=true; break; fi
  sleep 1
done
[[ "$pg_ready" == true ]] || { echo 'PostgreSQL readiness timed out' >&2; exit 1; }
# Read-only identity check via TCP and generated credential before any database mutation.
jobs -pr | grep -Fxq "$pg_pid"
[[ "$(head -n 1 "$fixture/pgdata/postmaster.pid")" == "$pg_pid" ]]
env -i PATH="$PATH" LD_LIBRARY_PATH="$RETAIL_PG_LIB" PGPASSWORD="$fixture_password" PGCONNECT_TIMEOUT=3 "$RETAIL_PG_BIN/psql" -X \
  -h 127.0.0.1 -p "$pg_port" -U ec_outbox_fixture -d postgres \
  -v ON_ERROR_STOP=1 -v expected_dir="$fixture/pgdata" -v expected_port="$pg_port" <<'SQL'
SELECT current_setting('data_directory') = :'expected_dir'
   AND current_user = 'ec_outbox_fixture'
   AND host(inet_server_addr()) = '127.0.0.1'
   AND current_setting('port') = :'expected_port' AS fixture_ok \gset
\if :fixture_ok
CREATE DATABASE ec_outbox_test;
\else
\echo PostgreSQL fixture identity mismatch
SELECT 1 / 0;
\endif
SQL

cat > "$fixture/kafka.properties" <<EOF
process.roles=broker,controller
node.id=1
controller.quorum.bootstrap.servers=127.0.0.1:$controller_port
listeners=PLAINTEXT://127.0.0.1:$kafka_port,CONTROLLER://127.0.0.1:$controller_port
advertised.listeners=PLAINTEXT://127.0.0.1:$kafka_port
controller.listener.names=CONTROLLER
inter.broker.listener.name=PLAINTEXT
listener.security.protocol.map=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT
log.dirs=$fixture/kafka-data
auto.create.topics.enable=false
num.partitions=3
default.replication.factor=1
min.insync.replicas=1
offsets.topic.replication.factor=1
transaction.state.log.replication.factor=1
transaction.state.log.min.isr=1
group.initial.rebalance.delay.ms=0
EOF
kafka_env=(env -i "PATH=$JAVA_HOME/bin:$PATH" "JAVA_HOME=$JAVA_HOME"
  "KAFKA_OPTS=-XX:-UseBASE64Intrinsics" "KAFKA_HEAP_OPTS=-Xms256m -Xmx512m")
cluster_id="$("${kafka_env[@]}" "$RETAIL_KAFKA_HOME/bin/kafka-storage.sh" random-uuid)"
"${kafka_env[@]}" "$RETAIL_KAFKA_HOME/bin/kafka-storage.sh" format --standalone -t "$cluster_id" -c "$fixture/kafka.properties"
"${kafka_env[@]}" "$RETAIL_KAFKA_HOME/bin/kafka-server-start.sh" "$fixture/kafka.properties" > "$fixture/kafka.log" 2>&1 &
kafka_pid=$!
kafka_ready=false
for attempt in {1..12}; do
  jobs -pr | grep -Fxq "$kafka_pid" || { echo 'own Kafka stopped' >&2; exit 1; }
  if kafka_identity=$("${kafka_env[@]}" timeout 10 "$RETAIL_KAFKA_HOME/bin/kafka-cluster.sh" cluster-id \
      --bootstrap-server "127.0.0.1:$kafka_port" 2>/dev/null); then
    printf '%s\n' "$kafka_identity" | grep -Fxq "Cluster ID: $cluster_id" \
      || { echo 'Kafka fixture identity mismatch' >&2; exit 1; }
    kafka_ready=true
    break
  fi
  sleep 1
done
[[ "$kafka_ready" == true ]] || { echo 'Kafka readiness timed out' >&2; exit 1; }
jobs -pr | grep -Fxq "$kafka_pid"
kafka_identity=$("${kafka_env[@]}" timeout 10 "$RETAIL_KAFKA_HOME/bin/kafka-cluster.sh" cluster-id \
  --bootstrap-server "127.0.0.1:$kafka_port" 2>/dev/null)
printf '%s\n' "$kafka_identity" | grep -Fxq "Cluster ID: $cluster_id"
jobs -pr | grep -Fxq "$kafka_pid"
"${kafka_env[@]}" "$RETAIL_KAFKA_HOME/bin/kafka-topics.sh" --bootstrap-server "127.0.0.1:$kafka_port" \
  --create --topic retail.ec.order-events.v1 --partitions 3 --replication-factor 1
# 対象テストのfixture marker、専用資格情報、cluster ID等を渡してそのテストを実行する。
# exit すれば上記trapがこのshell自身の2つの子PIDだけを停止する。
```

PGの `initdb -L` はDebianから抽出した共有ファイルを明示し、`postgres -k ''` でローカルUnixソケットを作らない。fixtureの権限や資格情報は本番の認可試験を代替しない。Kafkaは単一ノードPLAINTEXTのローカルfixtureに限定する。実環境のTLS/IAM/ACLや複製は既存設計・CIで別に検証すること。

## Keycloak・SMTP・Chromium

- Keycloakは `cp -a "$RETAIL_KEYCLOAK_HOME" "$fixture/keycloak"` のように専用コピーを作る。合成テスト用realm、認証情報、別の未使用ポートを使い、`start-dev --http-host=127.0.0.1 --http-port=<fixture-port> --hostname=http://127.0.0.1:<fixture-port> --health-enabled=false --metrics-enabled=false` のようにloopback住所を固定する。管理ヘルス/metrics用の別リスナーを無断で公開しない。起動後に対象PIDのlisten先を確認し、loopback以外なら停止する。実ユーザーのIdP・SMTP・DBを接続しない。
- Keycloakメール検証では `python3 infra/local/validation/smtp_sink.py "$fixture/synthetic-mail"` を使うと、`127.0.0.1` のランダムポートを標準出力に一度表示する。対象realmのSMTP host/portをこのloopback fixtureに設定し、当該合成fixtureだけでSMTP認証・SSL・STARTTLSを使用しない。実環境の設定を変更しない。専用の合成宛先・合成本文のみを扱う。SMTP sinkはメッセージをローカルの一時ファイル（最大256KiB/件）に保存し、転送・外部ネットワーク接続・実資格情報を処理しない。停止は自分が起動したプロセスに限り、試験後は合成メールを削除する。本番SMTPのTLS/認証試験の代替ではない。
- ChromiumはDebianの **headless shell + chromium-common** だけを展開する。Playwright等の対象テストから明示的に `executablePath: process.env.RETAIL_CHROMIUM_HEADLESS_SHELL` を利用し、合成データ・使い捨てprofile・ローカルURLに限定する。フルブラウザやDockerが動くとは主張しない。OSのsandbox/AF_UNIX等が利用できず起動できない場合は、制約を解除するのではなく対応可能なCI/環境で実施する。

この補助はテスト実行の再現性を改善するだけで、実機試験・CIの成功を保証しない。実際に実行した検査、未実施のDocker/Compose検査、環境で阻まれた検査を区別して記録する。
