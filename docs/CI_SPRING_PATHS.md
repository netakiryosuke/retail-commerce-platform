# Spring CIのネイティブpaths運用（#206）

今回の変更は、1つのSpring matrixの対象をスクリプトで絞る旧 #304 案ではなく、各基盤のworkflow単位でGitHub Actionsの `pull_request.paths` を使用する。共通の実検査は `.github/workflows/spring-verify.yml` の reusable workflow に集約。各callerは固定service名のみ指定し、`push: main` にpaths制限を設定しない。現行Spring Boot 7基盤は全て独立Maven moduleで、通常のJava/SQL/テスト変更に他基盤のbuildは不要。

## PR時の選択

- `services/{member,product-master,inventory,ec,mock-psp,point,core}/**` の通常の基盤内変更は該当基盤のみ。複数基盤の変更は各callerが独立して起動する。
- 各serviceのPOM / Maven wrapper / .mvn / service-local OpenAPI、中央API仕様 `docs/api`、共有イベント `docs/events`、共通設定・CI・Harness・ルートの未知経路は安全側で全Springを対象。OpenAPI中央検査と既存Web/Kafka workflowの選択は変更しない。
- `infra/local/kafka/**` は出荷・ポイント・基幹（EC/point/core）を対象とし、Kafka自身の既存workflowも維持。その他のinfraは共有扱い。
- 既知の独立Webアプリ内変更、README.md / docs/ROADMAP.mdのみはSpringを起動しない。その他の文書は承認済み契約や検査対象かを区別できないため全対象。先にすべてを含むnative pathsから不関係と確認済みのディレクトリのみ除外し、共有ファイルを再包含する。未知の新規パスは全対象へ倒す。
- 基盤そのものの追加・削除・非tree化・未知inventoryは中央Workflow CIでfail-closedし、検査対象の見落としを認めない。現行guardはBASE/HEAD/mergeのすべてに同一の固定7基盤集合を要求するため、新基盤の追加・既存基盤の削除を同じPRでcallerとinventoryだけ修正して通すことはできない。将来の基盤変更時は、別途事前にPO承認されたinventory guardの移行設計で安全な切替手順を定める。

## 品質gate・制約

- 共通verifyの既存Temurin/Node/Spectral、Maven clean verify、smokeは変更しない。認可はcontents:read、checkout credentials非保持。既存Workflow CIのbase checkout/Harness0.7.0 check-diff/4規約のPASS・WAIVED判定、actionlint、既存App/roadmapテスト、中央OpenAPI検査、常時gateを維持。追加のnative pathsテストと固定inventory検証は対象選択スクリプトではない。
- GitHubのPR paths判定は3-dot diff、最初の300ファイルに限られる場合がある。常時実行する中央Workflow CIの300変更パス上限、merge-base取得不能時の失敗、rename境界検査を維持する。renameはGitHub側の判定で旧パスが隠れる可能性があるため、既存境界にSpring build/contract・Kafka・文書only・未知appの境界を加える。境界をまたぐ移動は別PR（削除/新規追加）に分割。公式: [paths filters](https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax#onpushpull_requestpull_request_targetpathspaths-ignore)。
- `node --test .github/ci-native-spring.test.mjs` はcaller宣言の限定globのローカル模擬と実Git履歴によるinventory/rename/300差分guardの確認であり、Hosted上のpathsイベント判定の実測ではない。GitHubによるpathsイベント判定そのものはHosted CIで実測し、全基盤push回帰、単一/複数/共有変更、合法skip、不正な変更の中央gate失敗を確認する。実測指紋のPO承認前にHarness例外台帳を変更しない。
- 現在個別Spring workflowをbranch protectionの必須チェックに設定していないというPO確認のもと、pathで合法skipする方式に切り替える。将来required checkの対象にする場合、skipされたworkflowのチェックがPendingになり得るため、別途常時実行の安定gateを設計し、PO承認を得る。Branch protection設定は本変更で操作しない。
- #296で追加された `.github/ci-targets.mjs` とそのテストは現在のnative event選択では使用しない。別の用途で不要と確認後の整理課題とし、本PRで無断撤去しない。
