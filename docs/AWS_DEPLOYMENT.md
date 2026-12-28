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

2026-12-28 UTC 確認。[AWS 公開価格表](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/index.json)の東京オンデマンド単価を使用（各行のリンクは更新される）。税・為替・契約割引・クレジットを含まない USD 概算。H は20または730、月額の時間按分係数 F = H / 730。単価の単位は時間、GB、件、月。各項目を丸めず合計し最後にセントに丸める。秒課金・最低料金・時間端数、作成待ちや月跨ぎで請求は変わる。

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

**比較時に変えられる条件**

- Graviton は共通10タスクを (5.5 × 0.04045 + 18 × 0.00442) × H に置換し、20時間で約 1.51 USD 減。JRE、Next.js ネイティブ依存、Keycloak 等の arm64 イメージと起動試験が前提。[Service Connect](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/service-connect.html) とその Cloud Map 利用は追加料なし。[プロキシ推奨分](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/service-connect-concepts-deploy.html)の 256 CPU units・64 MiB 以上をタスク枠内で確保し、JVM・接続プールを含む実測で増減する。
- RDS は共有インスタンスでも Spring 7本と Keycloak の計8 DB に所有者・接続ユーザーを分離し、PUBLIC の CONNECT を取り消す。他 DB 接続拒否を試験する。障害・復元単位を分けるなら db.t4g.micro 8台で 8 × (0.025 × H + 20 × 0.138 × F)。共有比で月 +2.43 / +88.83 USD（20 / 730時間）。性能は同等と仮定しない。
- 外向き通信をなくせる場合、[ECR api・dkr、Logs](https://docs.aws.amazon.com/AmazonECR/latest/userguide/vpc-endpoints.html) と Secrets Manager の [Interface Endpoint](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonVPC/current/ap-northeast-1/index.csv) 4種を1 AZ に置き、S3 Gateway を併用。4 × 0.014 × H + 5 × 0.01 で NAT 案より 0.48 / 8.29 USD 減。2 AZ なら固定費は倍。OIDC の内部名前解決・TLS と全依存の私設経路を検証できるまで NAT を残す。併設中は両方課金される。
- 非エクスポートの ALB 用 [ACM 公開証明書](https://aws.amazon.com/certificate-manager/pricing/) を想定。新規ドメイン、追加 CPU クレジット、独自 KMS 鍵、Private CA、WAF、詳細監視・ログ検索、追加バックアップ・再デプロイ、サポート費は採否または量が未定で金額不明。必要時は見積りに加えて承認を取り直す。
