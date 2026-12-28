# AWS デモの初期比較案（PO 相談用）

[Issue #24](https://github.com/netakiryosuke/retail-commerce-platform/issues/24) の設計資料。[構成書](ARCHITECTURE.md)と[業務フロー](BUSINESS_FLOW.md)に従い、購入から基幹計上までローカルで通した後、別 Issue で AWS 上の再現性を検証する。リージョン、予算、稼働条件、構成は未決定。PO の明示承認までアカウント操作・リソース作成は行わない。

## 比較と提案

東京（ap-northeast-1）で同じ少量の取引を月1回デモする仮定。短期は準備・リハーサル・実演・撤収を同じ月の連続20課金時間に収める。常設は730時間。いずれも各アプリ1タスク、DB は Single-AZ で、無停止や特定の SLA は保証しない。

| 案 | 月額概算 USD | 選ぶ条件と制約 |
| --- | ---: | --- |
| A 短期・自己管理 Kafka | 17.00 | 合成データを捨ててやり直せる場合。Fargate に KRaft 兼用ノード1台、複製数1。ECS サービス検出用のプライベート DNS 名を advertised listener に使う。タスク交換で一時ディスクとイベント履歴が消えるため、障害時は DB も含め再初期化する |
| B 短期・MSK Standard | 17.56 | 2 AZ に各1ブローカー。アプリ再起動をまたぐ再配信を試せる。作成・削除の待ち時間と最小構成の制約を事前に確認する |
| C 常設・MSK Standard | 529.60 | 随時アクセスが必要な場合。B と同じ台数で維持するため、単一障害点は残る。継続監視、更新、バックアップ運用が必要 |

**第一候補は B**。A との差は月約 0.56 USD で、ブローカー構築とデータ消失時の手戻りを減らせる。B は追加1時間あたり約 0.72 USD（従量通信・ログ増分を除く）。[Standard の2 AZ 構成](https://docs.aws.amazon.com/msk/latest/developerguide/msk-create-cluster.html)で kafka.t3.small と[採用 Kafka 版](https://docs.aws.amazon.com/msk/latest/developerguide/supported-kafka-versions.html)の組合せ、東京での新規作成可否、処理能力は未検証。kafka.m7g.large が必要なら 2 × (0.2635 − 0.0596) × 20 = 8.16 USD 加算し、A と再比較する。複製数2・最小同期レプリカ2では片系停止時に書込みが止まる。高可用性が必要なら別見積りとする。

## 算定根拠

2026-12-28 UTC 確認。[AWS 公開価格表](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/index.json)の東京オンデマンド単価を使用（各行のリンクは更新される）。税・為替・契約割引・クレジットを含まない USD 概算。H は課金時間（基本20または730）、月額の時間按分係数 F = H / 730。単価の単位は時間、GB、件、月。各項目を丸めず合計し最後にセントに丸める。秒課金・最低料金・時間端数、作成待ちや月跨ぎで請求は変わる。

| 項目・公式価格 | 台数・使用量と月額式 |
| --- | --- |
| [Linux Fargate](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonECS/current/ap-northeast-1/index.csv) | 顧客・管理 BFF 各 0.5 vCPU / 1 GB、Spring 7本（EC、商品、在庫、会員、ポイント、模擬 PSP、基幹）各 0.5 / 2、Keycloak 1 / 2。計10タスクで (5.5 × 0.05056 + 18 × 0.00553) × H。標準一時容量内。移行作業は起動時に行う想定 |
| [ALB](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSELB/current/ap-northeast-1/index.csv)・[IPv4](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonVPC/current/ap-northeast-1/index.csv) | 公開 ALB 1台、平均 0.1 LCU、2 AZ に公開 IPv4 各1個で (0.0243 + 0.1 × 0.008 + 2 × 0.005) × H。スケール時の IP 増加は別途 |
| [RDS PostgreSQL](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonRDS/current/ap-northeast-1/index.csv) | db.t4g.medium 1台、gp3 40 GB。0.101 × H + 40 × 0.138 × F。追加課金バックアップ 0 GB 想定。超過・削除後の有料保管は 0.095/GB月、例として10 GBで月 0.95 |
| A の Kafka | x86 1 vCPU / 4 GB で (0.05056 + 4 × 0.00553) × H + 専用プライベートゾーン 0.50。月内1回作成。[ECS サービス検出の登録料](https://aws.amazon.com/cloud-map/pricing/)とプライベート DNS 問合せは無料 |
| B・C の [MSK](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonMSK/current/ap-northeast-1/index.csv) | kafka.t3.small 2台、各20 GB。2 × (0.0596 × H + 20 × 0.12 × F)。追加スループット・階層ストレージなし |
| [NAT Gateway](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonEC2/current/ap-northeast-1/index.csv) | アプリと同じ AZ に1台、EIP 1個、月5 GB処理。 (0.062 + 0.005) × H + 5 × 0.062。全案で S3 Gateway Endpoint を併用 |
| [CloudWatch](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonCloudWatch/current/ap-northeast-1/index.csv) | 標準ログ月2 GB 取込、圧縮後月平均0.5 GB保管、標準メトリクスのアラーム4本。2 × 0.76 + 0.5 × 0.033 + 4 × 0.10 × F |
| [Secrets Manager](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSSecretsManager/current/ap-northeast-1/index.csv) | DB・OIDC 等12件、月1,000リクエスト。12 × 0.40 × F + 1,000 × 0.000005 |
| [ECR](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonECR/current/ap-northeast-1/index.csv)・[S3](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonS3/current/ap-northeast-1/index.csv) | イメージ5 GB、状態・合成データ等 Standard 1 GB を通月保持。5 × 0.10 + 1 × 0.025 + PUT/LIST 1,000 × 0.0000047 + GET 10,000 × 0.00000037 |
| [Route 53](https://aws.amazon.com/route53/pricing/) | 既存ドメイン配下に公開標準ゾーン1個を維持、課金対象の標準問合せ月1万件。0.50 + 10,000 × 0.40 / 1,000,000。ALB Alias 宛ては別途無料。ゾーンは時間按分しない |
| [転送](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSDataTransfer/current/ap-northeast-1/index.csv) | インターネット送信月2 GB を無料枠消費済みとして 2 × 0.114、AZ 間は課金対象の両端合算月2 GB × 0.01（EC2 地域内料金）。NAT 処理とは別に計上 |

検算用に、全案共通のデータ量・通月保管等は月 3.1369 USD、共通の稼働分は 0.58072 × H + 10.72 × F。これに A または B・C の Kafka 行を一度だけ加える。構築・削除の待ち時間は未実測。B で月内のデータ量を変えず全リソースに予備時間を見込むと、H = 30 で月 24.77 USD、H = 40 で月 31.98 USD となる。20時間を複数回に分ける場合は起動ごとの最低課金、再取得データ量、ゾーン再作成分も見直す。

**比較時に変えられる条件**

- Graviton は共通10タスクを (5.5 × 0.04045 + 18 × 0.00442) × H に置換し、20時間で約 1.51 USD 減。JRE、Next.js ネイティブ依存、Keycloak 等の arm64 イメージと起動試験が前提。[Service Connect](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/service-connect.html) とその Cloud Map 利用は追加料なし。[プロキシ推奨分](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/service-connect-concepts-deploy.html)の 256 CPU units・64 MiB 以上をタスク枠内で確保し、小型タスクの採用前にプロキシ込みで一斉起動と想定同時数での購入・出荷を試す。起動時間、CPU・メモリのピーク、接続プールの待ち時間、応答時間を実測し、メモリ不足による停止や処理遅延で合意した条件を満たせない場合は増量して再見積りする。
- RDS は共有インスタンスでも Spring 7本と Keycloak の計8 DB に所有者・接続ユーザーを分離し、PUBLIC の CONNECT を取り消す。他 DB 接続拒否を試験する。障害・復元単位を分けるなら db.t4g.micro 8台で 8 × (0.025 × H + 20 × 0.138 × F)。共有比で月 +2.43 / +88.83 USD（20 / 730時間）。性能は同等と仮定しない。
- 外向き通信をなくせる場合、[ECR api・dkr、Logs](https://docs.aws.amazon.com/AmazonECR/latest/userguide/vpc-endpoints.html) と Secrets Manager の [Interface Endpoint](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonVPC/current/ap-northeast-1/index.csv) 4種を1 AZ に置き、S3 Gateway を併用。4 × 0.014 × H + 5 × 0.01 で NAT 案より 0.48 / 8.29 USD 減。2 AZ なら固定費は倍。OIDC の内部名前解決・TLS と全依存の私設経路を検証できるまで NAT を残す。併設中は両方課金される。
- 非エクスポートの ALB 用 [ACM 公開証明書](https://aws.amazon.com/certificate-manager/pricing/) を想定。新規ドメイン、追加 CPU クレジット、独自 KMS 鍵、Private CA、WAF、詳細監視・ログ検索、追加バックアップ・再デプロイ、サポート費は採否または量が未定で金額不明。必要時は見積りに加えて承認を取り直す。

## 公開境界案と合格条件

```mermaid
flowchart LR
  U[顧客ブラウザ] --> L[公開 HTTPS ALB / 2 AZ]
  O[許可したスタッフ端末] --> L
  subgraph V[Private subnet / 公開 IP なし]
    W[顧客 BFF]
    A[管理 BFF]
    K[Keycloak / 顧客・スタッフ別 Realm]
    S[Spring 7サービス]
    R[(専用論理 DB 群)]
    Q[Kafka]
    W -->|Service Connect| S
    A -->|Service Connect| S
    S --> R
    K --> R
    S -->|Outbox| Q
    Q -->|購読| S
  end
  L -->|顧客 Web| W
  L -->|管理 Web| A
  L -->|認証リダイレクトなど| K
  W -.->|OIDC| K
  A -.->|OIDC| K
  S -.->|JWKS・サービス認証| K
```

実線は論理的な要求・データの向き。Kafka の接続開始は常にクライアント側。破線はサーバー側認証で、基本案では NAT から公開 ALB の正規 IdP 名に HTTPS 接続する。タスクは原則1 AZ に寄せ、RDS のサブネットグループと MSK は2 AZ にまたがる。

- [ALB リスナールール](https://docs.aws.amazon.com/elasticloadbalancing/latest/application/listener-rules.html)は 443 のみ開き、Host・メソッド・パスの許可リスト以外を固定403にする。顧客・管理ホストは各デモ画面（GET）、必要な静的資産（GET/HEAD）、ログイン開始・コールバック・ログアウトと個別の画面操作だけを列挙する。管理 Web とスタッフ Realm のブラウザ操作は承認済み送信元に絞り、スタッフ権限も確認する。任意 API 転送は禁止。
- [Keycloak](https://www.keycloak.org/server/reverseproxy) は専用ホストで顧客・スタッフの2 Realm に限定する。各 `/realms/{realm}/` 配下の `.well-known/openid-configuration`、`protocol/openid-connect/{auth,certs,logout}`、実フローに必要な `login-actions` の個別パスとログイン用 `/resources/` 資産だけを許可する。token（POST）・userinfo（GET）は [ALB の `source-ip` 条件](https://docs.aws.amazon.com/elasticloadbalancing/latest/application/rule-condition-types.html#source-ip-conditions)で NAT の固定 EIP（/32）のみ許可する。利用者が指定できる `X-Forwarded-For` 等のヘッダーは許可判定に使わない。追加のメタデータ・登録経路は #14 のフロー確定時に列挙する。Realm 全体を公開しない。
- `hostname-admin` だけでは Admin REST を遮断できない。Admin Console・REST（`/admin` 以下）、master・不要 Realm、管理ポート9000、health・metrics は外部拒否。管理は限定した VPC 内作業経路のみ。転送ヘッダーは信頼した ALB 由来に限定し、公開 hostname・issuer を固定する。
- SG は ALB から両 BFF と IdP の対象ポートだけを許可する。内部ヘルスプローブは必要ポートのみに絞る。全 Spring は公開ターゲットにせず、呼出元サービスの SG と Service Connect の許可ポートだけを受ける。DB は対応するサービスから TCP 5432、Kafka は EC・基幹・ポイントから認証付き TLS リスナーのみ（内部複製は別）。Spring 側でも署名・issuer・audience・期限・権限・注文所有者を検証する。

| 後続の実機試験 | 合格条件 |
| --- | --- |
| 正常認証 | 顧客・スタッフが各 Web でログイン・ログアウトできる。リダイレクト先は登録した HTTPS URI に一致。Discovery の issuer、トークンの iss、Spring の設定が Realm ごとに一致し、jwks_uri の鍵で署名検証できる |
| 拒否 | 外部から未知 Host、管理 API、不要 Realm、監視経路は拒否。管理ポート・全 Spring・DB・Kafka に直接到達できない。偽の転送ヘッダー、符号化・区切り違いのパス、顧客による管理操作、他人の注文参照、別 Realm・誤 audience も拒否し副作用がない |
| MSK 接続（B・C） | IAM 認証時、kafka.t3.small は[ブローカー当たり新規 TCP 接続が毎秒4件まで](https://docs.aws.amazon.com/msk/latest/developerguide/limits.html)。EC・基幹・ポイントの並列起動と切断後の一斉再接続を試し、接続失敗時も `reconnect.backoff.ms` とジッターで再試行を分散し、合意時間内に送受信が再開することを確認する |
| 業務 E2E | 合成顧客で購入し模擬決済、スタッフ出荷、基幹売上とポイントを照合。基幹停止中の売上を復旧後に同じイベント ID で再処理し、二重計上なし。部分返品後の純売上と残高も照合 |

## 再現・撤収と費用管理の案

1. **事前承認** — ローカル E2E 完了後、対象アカウント・リージョン・期限・公開範囲・費用を PO と合意する。月額と1回の予算を分け、[AWS Budgets](https://docs.aws.amazon.com/cost-management/latest/userguide/budgets-managing-costs.html) の実績50/80/100%・予測超過を担当者へ通知する案。集計遅延があり強制上限にはならない。作成権限・台数の制限、期限による撤収予約、手動停止担当を併用する。
2. **再現** — Terraform と provider 版・ロックファイル、イメージ digest、Realm 定義、DB migration、トピック、架空の会員・SKU・在庫・ポイントの seed 版を記録する。暗号化・ロック・アクセス制限付き state、DNS・証明書、ECR をデモ用スタックから分離する。秘密値を Git・出力・ログへ残さず、実行時に専用権限で取得する。差分・削除対象をレビュー後、隔離した環境で構築し上記試験を行う。
3. **撤収** — 入口を閉じ、新規処理を停止する。Outbox・Kafka の遅延、DLT と計上結果を確認する。合成データは原則廃棄し、保管が必要な場合だけ[最終スナップショットと自動バックアップ保持](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/USER_DeleteInstance.html)を承認対象にし、削除期限と担当者を決める。対象 state と環境タグを照合し、削除計画に従いタスク、MSK、RDS、ALB、NAT・EIP、Endpoint、ENI、検証用 DNS・ログ・秘密を撤去する。失敗時は残存物を再確認し、削除完了まで担当を外さない。
4. **残額確認** — B/C でタスクだけ止めても ALB・公開 IP・NAT・MSK・RDS ストレージだけで月換算 (0.0243 + 3 × 0.005 + 0.062 + 2 × 0.0596) × 730 + 40 × 0.138 + 40 × 0.12 ≈ 171.29 USD。さらに RDS 計算料がかかり、[停止しても連続7日後に自動起動](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/USER_StopInstance.html)する。撤収後も ECR・S3 の旧版、スナップショット、保持ログ、ゾーン、未解放 IP 等を棚卸しし、請求反映後にリージョン別・サービス別に照合する。
5. **復旧** — 新しい環境に同じ版を展開し、空 DB から再投入して E2E を再現する。保存データを復元する場合は別 DB に戻し、Outbox・処理済み ID・Kafka の再生位置を突合してから入口を開く。スナップショットだけでイベント復旧を保証しない。

**PO と決めること** — 東京でよいか、利用頻度・準備時間・許容停止時間とデータ消失範囲、A/B/C と予算上限・超過時の停止判断、ドメイン・スタッフ接続元、DB 共用可否、データ保持期限、終了時の担当者。合意後に実装・デプロイ用 Issue で単価と提供条件を再確認する。
