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
- Harness 0.6.0 は java、java-quality、spring、testing を選択する。layered と ddd は未選択。SARIF の選択規約 ID を [0.6.0 の規約一覧](https://github.com/netakiryosuke/spring-api-harness/blob/v0.6.0/docs/rules.md)に基づく固定の33件と照合する。Harness や規約セットの更新時は `check-harness.py` の `EXPECTED` と `UNSELECTED` を見直す。対象のない `testing.data-jdbc-sql` のみ理由を照合して対象外と表示する。未選択・対象外を PASS に数えない。想定外の SKIPPED、ERROR、欠落、違反は失敗。別の一時ディレクトリで違反例と構文エラーを実行し、終了コードと規約別の結果を照合する。
- smoke.sh は一時的な Compose プロジェクトで実 DB、Flyway の適用履歴、非スーパーユーザー、ヘルス応答と管理情報の非公開を確認し、専用ボリュームごと片付ける。試験時のみ DB をループバックの動的ポートで公開し、`RegistrationIT` を同じ DB に接続して並行登録・ロールバック・昇格を確認する。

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
