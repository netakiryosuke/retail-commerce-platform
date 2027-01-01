# EC所有者・runtime分離の隔離検証（#53 前提）

このfixtureは **新規使い捨てDocker Compose DBのみ** を対象とする。通常の `services/ec/compose.yaml`、`init.sql`、`smoke.sh`、Flyway V1〜V3、運用ロールには変更を加えない。既存DB/volumeの所有権移行、source接続・レプリカ・publication/subscription、本番/RDS、実資格情報、EC業務API、運用ACLの確定は対象外。

`services/ec` のクリーンなGit checkoutで、専用のローカルDocker環境から次を実行する。scriptは同じHEADから新規 `clean package -DskipTests` で成果物を作り、SHA-256を検証の前後で照合する（通常のMaven verify/テストを代替しない）。現時点では既存CIに組み込んでいない。

```bash
bash role-isolation-smoke.sh
```

ローカルDocker endpointのみ（DOCKER_HOST指定・SSH/TCP contextは拒否）でランダムな専用project/volume/networkと合成パスワードを作り、DB・HTTPをホストへ公開しない。既存名/所有ラベルと衝突すれば停止し、後片付けは自分のprojectだけ。grantや検証は新規初期化時に設定されたランダムなDB fixture markerも確認してから実行する。migration用 `ec_owner` が変更していないV1〜V3をFlywayで適用し、専用grant serviceはfixtureだけの最小cart操作権限を付与（member trade gateのruntime権限は付与しない）。runtimeには `ec_app` の資格情報のみ・Flyway停止で起動し、owner・履歴・権限・通常cart書込/rollback残存0・過剰なDML/DDL/履歴権限の拒否・再起動後の権限再確認を検証する。このACLは検証専用であり、運用ACL承認を意味しない。実際の既存volumeへの所有者変更や復旧手順は別設計判断。同一購読テーブルの別所有者・購読運用資格情報の分離と原価非複製は後続で実PG検証する。
