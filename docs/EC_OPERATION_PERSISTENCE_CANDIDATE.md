# EC 外部操作結果永続化 V6 候補（未マージ）

#117 の承認済み EC_PHYSICAL_ERD.md §6、EC_DATA_MODEL.md §復旧、#16、UC62–65 の既存契約に合わせる。#73 の予約・解除結果、#76 のポイント/決済/正式引当結果の永続追跡を可能にする2表（ec_operations / recovery_replays）の前提DDL。#504 の V4（5070b5965e37b8304fa437ccc2318447d14b91aa）、#54 の V5（2ec9c44f088d4b5367aa3cc9ac33cd95d9f3bd92）を依存候補として合わせる。両作業枝および既存V1–V5ファイル自体は不変更。

- 同一主体・操作・キーの一意、確認済みケース参照のNULL許容一意、再試行要求キーの一意、復旧検索インデックスを承認済ERDに従い実装。
- 確認済みケース参照と元操作の一致は複合外部キーで保護する。DB制約は担当者の本人確認、ケースの真正性、MFA、再試行可否の業務判断、元外部キーの維持を代替しない。
- Checkout/Orderの参照は実在FK。return_id/closure_request_idは承認済UUID列を持つが、対象表のDDLは当候補前提には未存在。後続の各表で整合制約を確定する。対象種別の組合せ・未確定中の別キー起動可否・旧leaseの無効化・外部操作結果と注文成立の同一TX保証は既存業務UCの責務。状態・用途の判断をDBトリガーで代用しない。
- 操作状態/再試行状態は現行API仕様と一致。attempt_count の物理型は承認ERDのinteger。公開上限や将来の拡張は変更しない。次回時刻/結果参照/エラーはNULL許容。外部操作キー及び入力digestの生成方式を決めない。生のcapability、個人情報、外部秘密、応答本文の保存列を設けない。
- カートUC20/22/24/25/26の冪等・旧capability照合は、EC_CART_IDEMPOTENCY_CANDIDATE.md の別途未承認案。ec_operationsは外部業務操作の結果追跡であり、その代用としない。
- 本候補はRepository/ApplicationService/HTTP/外部API接続、実環境操作を含まない。注文Outboxの本番DDL接続および会員閉鎖/返品の別業務表は後続。V900000の既存型付きOutbox専用fixtureは維持。
- 検査対象manifestはV4/5/6の必要行のみ。Harness例外台帳は変更しない。POMの正確な承認の取得までマージ禁止。
- `services/ec/verify-operation-migration.sh` は非rootでPG実バイナリ（PG_BINDIRまたはpg_config）を用いる隔離fixture。独自データディレクトリ・Unix socketのみ、既存DBに接続せずV1–V5 seed→V6 DDL rollback→forward→否定制約・業務行rollbackを確認する。Java/Harness/PG未測定（当作業環境にJava25、Maven、PG、Dockerがない）。実測後の独立レビュー/必須CI待ち。
