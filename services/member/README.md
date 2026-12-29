# 会員サービスの開発基盤

[Issue #22](https://github.com/netakiryosuke/retail-commerce-platform/issues/22) の範囲は起動と死活確認まで。[会員設計](../../docs/MEMBER_LIFECYCLE.md) の A（#29）では登録と昇格の内部処理までを扱う。

`RegistrationService` は本人認証・メール確認済みの主体を前提に、会員と登録時の同意、認証対応を同じトランザクションで保存する。会員コードは内部 ID と別にランダムな UUID を発行し、コード衝突だけを最大3回まで試行する。同一主体の競合は全体をロールバックする。Keycloak での検証は #30、HTTP API、再送の冪等結果と同意変更は #31 で接続する。

## CI と同じ確認

Linux、JDK 25、Python 3.9 以上、Bash、OpenSSL、curl、Docker Compose v2（検証版 2.40.3）を使用する。以下は `services/member` で実行する。初回は Maven Central と Docker Hub に接続する。厳しい umask の環境では、秘密値を含まない `init.sql` がコンテナの postgres ユーザーから読めることを確認する。

```bash
./mvnw -B -ntp clean verify
python3 check-harness.py
./smoke.sh
```

- Maven Wrapper 3.4.0 は Maven 3.10.3 の SHA-256 を検証する。Spring Boot 4.2.1 のテストでは DB 接続失敗を模擬し、実 HTTP で 503 と詳細非表示を検証する。
- smoke.sh は一時的な Compose プロジェクトで実 DB、Flyway の適用履歴、非スーパーユーザー、ヘルス応答と管理情報の非公開を確認し、専用ボリュームごと片付ける。試験時のみ DB をループバックの動的ポートで公開し、`RegistrationIT` を同じ DB に接続して並行登録・ロールバック・昇格を確認する。

## 規約の適用範囲

[Harness 0.6.0](https://github.com/netakiryosuke/spring-api-harness/blob/v0.6.0/README.md) の `check` で java、java-quality、spring、testing、layered、ddd を選択する。
[パッケージ規約](https://github.com/netakiryosuke/spring-api-harness/blob/v0.6.0/docs/architecture.md)に合わせ、`com.netakiryosuke.member` 配下の Domain に entity・valueobject・repository、Application に service・port・port.contract を置く。
Repository は Spring Data 形式の `findById` と `save` を公開し、実装は JDBC を使う。版 0 は同意を含む新規登録、既存会員は版と会員コードが一致する仮会員の昇格に限る。

[公式規約一覧](https://github.com/netakiryosuke/spring-api-harness/blob/v0.6.0/docs/rules.md)の48件を固定し、44件の PASS と次の4件の SKIPPED（理由も一致）を照合する。規約の無効化や例外承認はない。適用条件や版を変更したら `check-harness.py` の期待値も見直す。

| 規約 | 現在の対象と見直す時点 |
| --- | --- |
| layered.four-layers | 業務 HTTP 層は #31 で導入するため、四層必須の設定はその時点で有効化する。依存方向は現在も検査する |
| layered.module-internals | 単独モジュールで他モジュールの内部パッケージ指定がない。連携対象追加時に見直す |
| ddd.enum-persistence | 永続化する Java enum がなく保存方式は未設定。導入時に方式を決める |
| testing.data-jdbc-sql | DataJdbcTest の @Sql 参照がない。実 DB では Flyway と SpringBootTest を使う |

別 Goal の範囲は次のとおり。dependencies は Maven 実効設定や Git 差分の検査で、依存追加のない今回は適用せず、比較元の取得と承認手順を含めて CI 設計時に検討する。SQL は JDBC と Flyway が対象になり得るが、SQLFluff 等の取得・実行環境と PostgreSQL 方言の設定を別途検討する。現状は更新件数の検査と実 DB 試験を行い、SQL 静的検査は未実施。OpenAPI は契約ファイル導入時に対象を決める。

## 手元で起動を維持する

ビルド後に同じシェルで実行する。パスワードはローカル専用。ログやファイルに残さず、外部サービスの資格情報を使用しない。

```bash
export DB_ADMIN_PASSWORD="$(openssl rand -hex 24)"
export MEMBER_PASSWORD="$(openssl rand -hex 24)"
docker compose up -d --wait
curl -fsS http://127.0.0.1:8080/actuator/health
```

正常時は HTTP 200 と `{"status":"UP"}` を返す。DB のポートは公開しない。停止は `docker compose down`。既存データを再利用するときは同じ認証情報が必要。ローカル DB を破棄してよい場合だけ `docker compose down -v` を使う。JAR を再ビルドしたらコンテナを再作成する。

初期化時だけ `init.sql` で専用ロールを作る。以降は Flyway が起動時に `src/main/resources/db/migration/V<連番>__<説明>.sql` を適用する。履歴は public、業務用スキーマは member。適用済み SQL は編集せず、修正も次の版に追加する。

## 版の更新時

[Spring](https://spring.io/security/)・[PostgreSQL](https://www.postgresql.org/support/security/17/)・[Maven](https://maven.apache.org/security.html) の修正情報と OSV を確認し、CI の Temurin 25.0.5.1+2 と Compose の JRE・PostgreSQL 17.12 のダイジェストを更新する。ビルド用プラグインの依存上書きは [Plexus Utils](https://github.com/advisories/GHSA-6fmv-xxpf-w3cw) と [Commons Lang](https://github.com/advisories/GHSA-j288-q9x7-2f5v) の修正版を使うため。上流更新時に解決版を再確認する。
