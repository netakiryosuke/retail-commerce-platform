# #147/#468 BFF 実PostgreSQL Hosted CI案（未承認）

**開発チーム（Dot）｜設計候補。** 正本は [#147](https://github.com/netakiryosuke/retail-commerce-platform/issues/147)、[#468](https://github.com/netakiryosuke/retail-commerce-platform/pull/468)、[#206](CI_SPRING_PATHS.md)、AGENTS.md。調査main `8760edd5c57e57817089961356eb06d64cd186e6`。本案はworkflow変更・依存追加・実行を承認するものではない。

## 現状と安全上の前提

- 既存 [Web CI](../.github/workflows/storefront.yml) は `discover/verify/gate` と各appのnpm ci/ls/lint/typecheck/test/buildを実行するが、`test:postgres` は別スクリプトなので通常 npm test（`test/*.test.ts`）から実行されない。
- member-admin は [既存runner](../apps/member-admin/db/run-local-fixture.py) が新規所有PGDATA、同UID/PID/実行ファイル/開始時刻、同netns、専用loopback listener、system ID・一時markerを確認し、実PG17.12/Node26.15.1の初期化・staff session testを行う。guardを緩めない。
- storefront は [init-local.sql](../apps/storefront/db/init-local.sql) と実PGテストが存在するが、mainには同等の所有証明付きrunnerがなく、URL/psql変数を受け取る。#468も005 migration/参照/PGテストの変更であり、任意URLを安全な所有fixtureと証明するrunnerではない。storefrontのguard/runner整備は別スライスとし、実環境接続を許可する汎用URL経路にしない。
- 現行runnerをDocker servicesのDBへ向けると同UID/PID/netns・PGDATAの証明が成立しない。#205の固定Debian13 PG17.12抽出物をUbuntu24.04へ直接展開する実行互換性も未確認。機械的にservice containerを追加したりguardを変更したりしない。

## 最小Hosted構成候補

既存Web CIの通常verifyは無変更。既存discoverに2つのboolean出力を追加し、固定対象の `storefront-postgres` と `member-admin-postgres` の独立job（または固定引数のreusable workflow）を起動する。両者に相互のDB/資格情報/volumeを渡さない。

| PRの差分（全パスを確認） | 実PG対象 |
| --- | --- |
| storefront内のみ | storefrontのみ |
| member-admin内のみ | member-adminのみ |
| 両app変更 | 両方 |
| 独立したadmin/core-adminのみ | 両方skip |
| CI/共通toolchain・契約・共有/未知パスまたは判定不良 | 両方（判定不能で安全に実行できなければgate失敗） |
| main push | 常に両方 |

既存Web triggerは維持し、PRは取得済みbase/HEADを検証して差分をNUL区切りで読取、renameを削除/追加両側として扱う。固定app名以外をshell命令として展開しない。#206中央の300パス/rename/inventory/Harness gateを変更しない。既存gateに2 jobと選択結果を追加し、選択されたjobはsuccess必須、選択されないjobは正当なskipの場合だけ認める。discover不成功・不明値・cancel/failureは通さない。個別workflow/チェックの分割によるbranch protection変更は行わない。

## 実行方法案（独立隔離fixture）

1. `pull_request` / `push` 標準Hosted runner、`contents:read`、checkout credentials非保持。既存pin付きactionを使い、対象appのlockfileでnpm ciを実施。外部secret、App credential、`pull_request_target`、書込token、外部DBは一切用いない。
2. **承認済みdigestのDebian13実行環境を別途確定後**、PG17.12 server/client/libpqとNode26.15.1を[#205固定配布元・SHA](../infra/local/validation/bootstrap.sh)で検証して私有一時領域へ展開。#205全ツール（JDK/Keycloak/Kafka/Chromium）は不要なのでダウンロードしない。Ubuntuへの未検証ELF取り込み・apt latest・version曖昧tagを禁止。検証済みDebian13基盤イメージと必要OS libraryを固定し、互換性と版を検証する小PRが先行条件。
3. テストは1 appごと独立した非rootコンテナまたは同等の専用Linux実行境界で、外部ネットワークなし（loopbackのみ）、Docker socketなし、host PID/ネット共有なし、privilegedなし、既存mount/volumeなし。checkoutとnpm済み依存は必要最小のread-only入力、書込は新規私有tempだけ。Node/pg依存のOS/ABI互換性を実測してからこの方式を採用する。外部ネットワークを要する依存取得は隔離試験前の既存npm/固定toolchain取得段階だけに限定。
4. 同じ非root UID/netnsで新規PGDATAをinitdb、SCRAM、一回限りのランダムowner/app password、専用未使用非5432ポート、postgres `-h 127.0.0.1 -k ''`。secretは私有ファイル/子プロセス環境のみ、shell trace/argv/stdout/artifactへ出さない。専用owner・非owner app役割を既存契約のまま作成。既存listener衝突なら中断し他processに接続しない。
5. member-adminは既存 `python3 db/run-local-fixture.py --data-directory <private> --pg-bin <verified> --pg-lib <verified> --node-bin <verified>` を専用生成owner passwordで実行。storefrontは同等のguardを備えた専用runner実装の承認後に既存init-local.sqlとNode実テストを呼ぶ。fixtureが#468を含む候補HEADの005 migration/テストを実際に使用することを照合。単なるnpm test成功、envなしskip、モック成功を実PG成功と扱わない。
6. 実際にopt-in PG試験が0件ではなく、失敗/skipなしで全件終了することを出力集約から検査し、固定ステージ/件数だけを出力。名前・password・URL/marker/SQL例外生値は出力しない。有限timeout、成功/異常/cancel時の停止は自身が起動したPID/開始時刻/data/exe/netns/システムIDを再証明し、停止確認後のみ私有tempを破棄。失敗時は他資源を停止・削除しない。Hosted終了で使い捨てcontainerが破棄されることも確認。

## 先行するローカル隔離検証

Dot cloudで実行コンテナ/固定Debian13 toolchainが利用可能なら、まずmember-adminの既存runnerを同一UID・同一netnsの新規私有PGDATAでそのまま動かす。Dockerや適合OSがない場合はguardを弱めずHosted環境の検証に回す。fixtureのPG17.12 server/client/libpqのSHA256は#205の承認済み `72443dcedfa0bdfa79dafdf414c18498b89929eeee1555e987c87154f3082fea`、`53466b127f3f6e95c7a30352db7fcdd7b83d2143a03efbdcd005032b5047aa83`、`b93ae6e06672919c28eb018e7e13af34f1a94fc357f21e28488d339faf53ec98`、Node26.15.1は `382e7f8a496c242fcfa2063d23d7904cb5b0629a6cb059e26548f047511e41ae`。毎回展開前に実ファイルのSHAを一致確認し、不一致/取得不可は停止。現在の実ファイル/コンテナの照合・実行は本提案では未実施。

storefront側はmember-adminの所有証明の最小再利用を別候補とする。test-only runnerと初期化/管理接続・テスト接続のfixture marker/system ID/PGDATA/port/start時刻・専用DB/role確認を追加し、既存の通常app接続経路・認証受理・業務権限を広げない。既存URLの既定値/実資格情報を受け取らず、guard不一致ならDDL/テスト操作前に拒否。#468 branchを無断変更せず、候補導入後に005との統合を検証する。

## 有効化前の確認

- 実PG17.12 toolchain固定とDebian13実行境界、storefront所有証明付きrunner、両appの#468実migration/PG試験を独立レビューし、合成値で初回/境界/rollback/ACL/再起動を実測する。
- PR単独app、両app、無関係app、共通/未知/rename、main pushの実Hosted job選択とgate正負例を確認する。秘密なし・他DB拒否・失敗時cleanup、実PG0件/skip/timeoutのgate失敗を確認。
- workflow候補の実Harness指紋（品質gate変更）を測定し、PO限定承認前に台帳登録・workflowのmain有効化をしない。既存通常Web CI/HarnessやApp/roadmap workflows、BFF認証範囲、#468 branch、本番設定は変更しない。

この案では上記未確定の実行環境とstorefront guardを勝手に決めず、docsのみを保存する。#468の現行実PG結果が未実測であることは引き続き明示する。
