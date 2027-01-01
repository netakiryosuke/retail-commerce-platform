# ポイントサービスの開発基盤

[ポイント基盤設計](../../docs/POINT_LIFECYCLE.md) ／ [API・ERD・ユースケース](../../docs/POINT_API_ERD_USECASES.md) のうち #85 は単体起動までを扱います。業務 Domain・業務テーブル・業務 API、イベント受信、認証連携および新規 BFF は対象外です。#145/#155 などの契約確定前に業務実装を開始しません。

JDK 25、Python 3、Docker Compose v2、Bash、curl、OpenSSL を用意し、このディレクトリで実行します。

```bash
./mvnw -B -ntp clean verify
./smoke.sh
export DB_ADMIN_PASSWORD="$(openssl rand -hex 24)"
export POINT_PASSWORD="$(openssl rand -hex 24)"
docker compose up -d --wait
curl -fsS http://127.0.0.1:8085/actuator/health
docker compose down
```

DB はホストに公開しません。専用 DB `point`、非 superuser のロール `point_app` を初期化し、Flyway が専用スキーマを作成します。Compose のネットワークとボリュームはプロジェクト単位です。既存ボリュームの再利用には初回と同じパスワードが必要です。ヘルスはホストのループバック限定で状態のみを返します。smoke.sh はランダムなポートの一時環境で適用履歴・権限・DB停止時503/DBのみ再起動での復旧・アプリ再起動・非公開範囲を確認し、試験用ボリュームを片付けます。

[会員基盤と同じ検査手順](../member/README.md) で Harness 0.7.0 の全 Java 規約セット、ビルド、埋め込み SQL、マイグレーションを検査します。OpenAPI は対象追加時に有効化されます。#68/#69 の例外は本サービスに適用していません。Domain 未実装時の規約違反や POM 例外は実際の検査結果に基づいて別途承認を得る必要があります。共通 CI の対象追加は別差分で扱います。

差分検査は完全な Git 履歴で以下を実行します。

```bash
./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.7.0:check-diff \
  -Dharness.repository="$(git rev-parse --show-toplevel)" \
  -Dharness.base="$(git rev-parse origin/main)" -Dharness.head="$(git rev-parse HEAD)"
```


## 口座・有効期限・履歴の内部永続化（#86）

V2は既存ERDの口座・期限世代・操作・履歴を対象とします。予約を含まない、呼出側で認証・注文順序・元配賦の検証が済んだ付与/取消のPointMutationのみ、同一READ COMMITTED TXで口座ロック/版、操作一意性、履歴、期限を保存します。[#239承認済み設計](../../docs/POINT_OPERATION_SEQUENCE.md) に従い、口座の実変更のみ操作にaccount_member_idと版の前後を記録します。DB復元は版0から保存版までの連鎖、操作内sequence、因果順での残高/原資/債務の差分と合計、期限世代開始/終了を検証します。公開表示履歴順は不変です。口座なし0pt初回成立を口座参照NULL/版NULLで保持でき、後続付与後も旧操作に履歴を結び付けられない物理制約を整えます。Consumerや冪等結果照会・認証・注文順序/配賦検証自体、予約、原資変動、手動調整、閉鎖処理、HTTP公開は後続です。予約紐付け等の版変動と履歴件数が一致しない業務は現在の永続化対象に含めず、復元時も拒否します。V2は未マージのためこの差分ではその定義を更新し、既存mainの適用済みmigrationは変更しません。既存環境に旧V2データが存在する場合は適用済みV2を改変せず、根拠あるデータ保全移行を別途設計します。

後続のApplicationServiceが業務単位の外側の`@Transactional`（READ COMMITTED）を所有します。RepositoryのMANDATORY参加は同じDataSourceの既存書込TXを要求し、途中例外を呼出側が捕捉してもrollback-onlyとする安全策であり、Repositoryが独立した業務TXを開始するものではありません。

GitHub Actionsのsmokeは専有Composeのランダムなマーカーを毎物理接続で確認したうえで、実DBの付与/取消、期限復元、ロールバック、版/重複拒否、不整合復元拒否を試験します。個人/本番DBでは実行しません。
