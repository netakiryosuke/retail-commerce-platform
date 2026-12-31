# AWS 環境設計（dev/demo と prod）

[Issue #24](https://github.com/netakiryosuke/retail-commerce-platform/issues/24) の構想設計候補。基準コミットは `c16ce5e34064e172badb422aae32e5e912d935c9`。旧[比較案](https://github.com/netakiryosuke/retail-commerce-platform/blob/16a7d01dbe3760db5c298ab2e3b3dc4201f67184/docs/AWS_DEPLOYMENT.md) を、[PO 方針変更](https://github.com/netakiryosuke/retail-commerce-platform/issues/24#issuecomment-8215602383) と [PO 構想合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/24#issuecomment-8215651716) に従い置き換える。費用・AWS アカウント操作・DNS/Tunnel 設定・実リソース作成・Terraform apply は未承認、本 Issue は文書設計のみ。

## 1. 方針と非目標

| | dev/demo | prod（本番想定の設計・IaCのみ） |
| --- | --- | --- |
| 目的 | 安価な短時間の全体 E2E、開発・デモ。合成データのみ | 実業務相当の責任分割・可用性・セキュリティを IaC で表現する |
| 第一候補 | 東京 Lightsail Linux 32 GB/8 vCPU VM 1台 + Docker Compose | 東京 VPC、複数 AZ、private ECS/Fargate、基盤別 RDS PostgreSQL Multi-AZ、MSK |
| 稼働 | 作成・起動・準備・実演・削除を含む2/4/6h。使わないとき削除 | 730h/月で比較、実配備・課金なし |
| 障害 | 単一障害点を許容、再作成。SLAなし | AZ 障害・タスク交換・DBフェイルオーバーを考慮。数値目標は後述の承認事項 |
| 外部入口 | Cloudflare Tunnel 等で必要な Web/OIDC 操作のみ | HTTPS ALB/WAF、必要な Web/OIDC 操作のみ |
| Kafka | 公式 JVM 版 apache/kafka 単一 KRaft | MSK Standard 複数 AZ・KRaft・TLS、用途別認証認可 |

devをprodに拡大して使い回すのではなく、独立した環境rootを作る。共通化はイメージ/契約/必要なmoduleに限定。devでも認証認可、DB所有権、公開境界、実Kafka、論理レプリケーション、再現性は省略しない。実PSP・実カード・実課金、実利用者データ、本番の運用開始は範囲外。ローカル購入→出荷→基幹計上 E2E 完成後に dev実配備を別 Issue で検証する。

## 2. 対象棚卸し（設計上の全体、実装済み数とは異なる）

[ARCHITECTURE.md](ARCHITECTURE.md) の Spring 7基盤を維持する。3 Web とする旧構成に対し、[Issue #19 の基幹UI PO合意](https://github.com/netakiryosuke/retail-commerce-platform/issues/19) および [CORE_SALES_EVENTS.md](CORE_SALES_EVENTS.md) は、基幹の独立 Next BFF・専用client/セッションDBを明記するため **4 Web** を計上する（基幹BFFのディレクトリ名は仮）。基準mainには storefront/admin/member-admin と member/ec/inventory/product-master の実装ディレクトリを確認したが、未実装サービスも費用・容量から除かない。構成書に残っているBFF DBなしの記述は業務DBなしの意味とし、#30・会員認証設計に基づくサーバー側認証ストアは別に計上する。

| 基盤・アプリ | 論理DB（名称は候補） | prod物理DB分離 |
| --- | --- | --- |
| Spring EC | ec | EC |
| Spring 商品マスタ | product_master | 商品 |
| Spring 在庫 | inventory | 在庫 |
| Spring 会員 | member | 会員 |
| Spring ポイント | point | ポイント |
| Spring 模擬 PSP | mock_psp | 模擬 PSP |
| Spring 基幹 | core | 基幹 |
| Keycloak（顧客/スタッフ別 Realm） | keycloak | 認証 |
| Next storefront/BFF | storefront_session | 認証 |
| Next admin/BFF | admin_session | 認証 |
| Next member-admin/BFF | member_admin_session | 認証 |
| Next 基幹/BFF | core_session | 認証 |

計 **12 アプリ（Spring 7、Next BFF 4、Keycloak 1）、12 論理DB（業務7、IdP1、セッション4）**、dev は物理PostgreSQL1台、prod は物理DB8基盤（認証に論理DB5）。BFF間もDB、接続ロール、暗号鍵、Cookie hostname、OIDC clientを分離する。Keycloakユーザー/IdPデータとBFFセッションは別DB、業務DBはBFFへ設けない。認証負荷/SLOから将来セッション基盤を独立物理DB化できるようにする。補助コンテナ（gateway、cloudflared、テストSMTP、証憑・商品画像用非公開ストレージ、初期化ジョブ）は別途計上。

業務の正本は各設計（[会員](MEMBER_LIFECYCLE.md)、[商品](PRODUCT_PRICE_TAX_INVENTORY.md)、[注文](ORDER_PAYMENT_SHIPMENT.md)、[ポイント](POINT_LIFECYCLE.md)、[返品/証憑](RETURN_REFUND_RECEIPTS.md)、[EC](EC_API_ERD_USECASES.md)、[模擬PSP](PSP_API_ERD_USECASES.md)、[基幹](CORE_SALES_EVENTS.md)）。基幹のみ商品マスタの用途限定原価APIを使用し、ECには原価を配信しない。契約の未承認部分をこのインフラ設計で承認・変更しない。

## 3. dev/demo：Lightsail + Compose

```mermaid
flowchart LR
  U[顧客ブラウザ] --> C[Cloudflare HTTPS]
  S[許可スタッフ端末] --> C
  subgraph VM[Lightsail 32GB / 8vCPU]
    T[cloudflared] --> G[入口 gateway / deny by default]
    G --> W[顧客 BFF]
    G --> A[EC 管理 BFF]
    G --> M[会員管理 BFF]
    G --> R[基幹 BFF]
    G --> K[Keycloak OIDC]
    W --> B[Spring 7サービス]
    A --> B
    M --> B
    R --> B
    B --> P[(PostgreSQL 12 DB)]
    K --> P
    W --> P
    A --> P
    M --> P
    R --> P
    B --> Q[Kafka KRaft]
    B --> O[(非公開オブジェクト保存)]
  end
  C -->|VM側から確立するTunnel| T
```

- Linux General Purpose public IPv4 の32 GB/8 vCPU/640 GB SSD を第一候補。公開IPを持つがアプリ用ポートは開けない（IPv4/IPv6 firewall両方）。IPv6-onlyはレジストリ・依存先の全IPv6到達が確認できたときだけ。VMにはビルド済み同一digestをpullし、JDK/npmビルドはCIで行う。管理は限定管理者の一時SSH経路（固定送信元、鍵、パスワード禁止、期限後閉鎖）としDocker socketをアプリに渡さない。
- Compose は入口ネットワークとサービス別の私設ネットワークを分ける。cloudflaredはgatewayのみ到達可能、gatewayはBFF/IdPのみ。Spring/DB/Kafka/SMTP/storageのhost `ports` 公開・host network・privilegedは禁止。内部でも認証、用途別ネットワーク/資格による最小到達範囲、TLSを基本とする。外向き通信は registry/認証/必要なシステム宛先へ絞る。単一VM root/Docker管理者の強い権限は残るため、実個人情報は禁止。ホストfirewallはDockerによるルール更新/IPv6経路を含め外部から実測する。
- PgとKafka、私設オブジェクトストレージは named volume に保存。ECの画像と証憑は非公開のストレージアダプター（ローカル実ストレージ/S3互換候補を後続Issueで選定）を通し、BFF経由の権限付き取得・原本不変を確認する。テストSMTPは合成宛先のみ、確認リンクを明示管理端末で取得、外部SMTPへの実送信禁止。小物をインターネットへ直接公開するためにサービスを追加しない。
- PostgreSQL 17 の業務7 + セッション4 + Keycloak1 DBを専用所有者/マイグレーション/実行roleで分離。PUBLIC CONNECTを取消、共有superuserやDB横断参照・書込を禁止。Pgへの外部接続なし。最初の接続上限案 Spring各5、BFF各4、Keycloak10 = 61接続、別にmigration/監視/replication枠を確保する（実装設定・max_connections・PGメモリで再調整）。各アプリは接続先・資格を環境設定から取得し、物理分離後も契約は維持する。
- 同一PostgreSQLクラスタ内の別DB間論理レプリケーションである点に注意。[CREATE SUBSCRIPTION](https://www.postgresql.org/docs/17/sql-createsubscription.html) の同一クラスタ制約を踏まえ、専用運用roleが商品側publication・logical slotを先に作成、EC側subscriptionを `create_slot=false` と明示slotで作る案。実PGで初回同期・再接続を検証し、アプリmigrationにsuperuserを付与しない。運用操作の順序を再現可能にする。
- [Kafka](https://kafka.apache.org/44/getting-started/docker/) 公式 `apache/kafka` JVM版の採用4.x digest固定、単一broker/controller KRaft。ローカル固定内部DNS advertised listener、controller listener非公開、RF1・minISR1、offset/transaction内部topic RF1設定、topicを事前作成し勝手なtopic生成を禁止、用途別producer/consumer資格・ACL。Native版は実験的な比較候補で第一候補にしない。Kafka/DBの再起動ではvolumeを保持、VM破棄時は合成データごと再seed。片系消失に耐えないことを明示。通信はTLS/SASL等の採用方式を結合テストで検証。

### サイジングと検証ゲート

| 内訳 | 暫定使用量 GB |
| --- | ---: |
| Spring 7 × 1–1.5 | 7–10.5 |
| BFF 4 × 0.5–1 | 2–4 |
| Keycloak | 2 |
| PostgreSQL | 2–4 |
| Kafka | 2–4 |
| OS・Docker | 2 |
| gateway/tunnel/SMTP/storage 等 | 1–2 |
| 合計 | 18–28.5 |

PO合意時の約17–26GBから独立基幹BFFと補助プロセスを反映。heapだけでなくJVM native/GC、Node、page cache、起動ピークを含む一次見積。32GBで十分という実証ではない。コンテナlimitとheapに余裕を持たせ、[Lightsail CPU baseline/burst](https://docs.aws.amazon.com/lightsail/latest/userguide/baseline-cpu-performance.html)（32GB一般型のbaseline 40%）を監視。32GBで複数反復を通し、16GB/4 vCPUは同等の試験が通る場合だけ採用する。

1. ローカルに近い全体を cold start。image pull、volume初期化、migration、Keycloak/メール確認、PG replication初期同期、Kafka topic準備を計測。healthとreadinessを区別し、依存障害時も無限起動ループにしない。
2. 平常/並列デモ（仮の5顧客＋2スタッフ）、全E2E、障害再起動で [docker stats](https://docs.docker.com/reference/cli/docker/container/stats/) と cgroup peak/OOM、free/disk I/O/CPU・burst残量、GC、Pg接続数・待ち/replication lag、Kafka lag、HTTP p95/エラー、ログ増加を記録。基準案はOOM/強制終了0、想定処理中の連続メモリ80%未満、ピーク90%未満、空きdisk20%以上、CPU burst枯渇時も業務成功。応答時間の閾値は実演要件と測定に基づきPO承認。CPU・RAM・ディスクの限界を独立に報告。
3. 2/4/6hは作成から削除確認までの枠。冷起動/実演/撤収を別に測り、2hで通せなければ4h/6hへ。初回image pull・障害復旧・削除遅延込みで確実に収まる時間を予算として選定する。VM増強や別サービス利用は再見積/PO承認。

## 4. 両環境の公開境界と認証

[Keycloak reverse proxy](https://www.keycloak.org/server/reverseproxy)・[hostname](https://www.keycloak.org/server/hostname) を前提。ホスト名は環境別、各BFF4つとIdP1つの別固定HTTPS hostname（実ドメイン未決定）。

| 経路 | 入口で許可する候補 |
| --- | --- |
| 顧客Web | 公開商品等GET/HEAD、必要静的資産、ログイン開始/コールバック/ログアウト、個別画面操作・Server Actionのみ |
| EC/会員/基幹管理Web | 各ホストを承認済みスタッフ接続元または認証済みAccess/VPNで限定、個別画面操作と認証経路のみ。staff Realm各clientのMFA・role・audienceも必須 |
| IdP顧客/スタッフRealm | realm固有 discovery/JWKS、authorization、logout、必要な login-actions（登録/確認メール/パスワード/OTP等実フロー分のみ）、必要なresourcesをメソッド＋経路で列挙。staffブラウザ経路はスタッフ限定 |
| 内部IdP token / userinfo | BFF・業務M2M専用私設経路のみ、ブラウザ/外部から拒否 |
| Back-channel logout | Keycloak→各BFF専用私設経路、callbackを外部汎用POSTとして公開しない。Keycloakから信頼済みCA・正常hostname/TLSで到達し、対象BFFの永続失効まで検証する |
| その他 | 未知host/path/method、任意転送先を含め既定403/404 |

Tunnelは公開ホストをgatewayへ割り当て、catch-all拒否。path/methodルールはgatewayで強制し、Cloudflare Accessを用いるならgatewayが署名・audienceを検証し、未検証ヘッダーで認可しない。originへ直通する別DNS/公開ポート禁止。内部のIdP URLは固定公開issuerを保持し、信頼されたprivate route（split DNS+同hostname/TLS、または固定内部接続先と公開issuer検証）から到達する。内部ルーティング不能なら外部 token/userinfo を開けて回避せず設計再検討。

prodの基本案は公開ALB/WAFからブラウザ、private内部入口からtoken・userinfo・BCL・管理用限定API。公開issuer/JWKSの整合は同一信頼hostname/TLSのprivate DNSか固定backchannel URLを検証。旧案のALB公開tokenルートを使う必要が生じる場合のみ、専用NAT EIP /32の [ALB source-ip condition](https://docs.aws.amazon.com/elasticloadbalancing/latest/application/rule-condition-types.html#source-ip-conditions) を追加レビュー。X-Forwarded-Forによる自己申告は認可に使わない。proxyが信頼した接続元からforwarded headerを上書き。実装前に Next Server Actions とメール確認/BCLの実際の経路を棚卸しし、prefixによるRealm全開放を避ける。

Admin Console/Admin REST（`/admin`）、master realm、管理/health/metrics（9000含む）、Spring全API・DB・Kafka・オブジェクト保存の外部接続禁止。hostname-admin設定のみでは遮断できない。IdP管理作業は認証付き私設運用経路、照会/無効化は会員基盤専用M2M資格。BFFにはAdmin資格を渡さない。

Auth.js v5 JWT Cookieはアプリ毎Secure/HttpOnly/SameSite/host-only、暗号化されたセッション参照のみ。Keycloakのaccess/refresh/ID tokenはサーバー側暗号化ストアで保管、BFFごとにDB/鍵/roleを分離。共有store原子更新、期限、世代管理、ストア停止fail-closed、復旧で旧世代/BCL失効を復活させない。[#170 実測](https://github.com/netakiryosuke/retail-commerce-platform/pull/170) では未信頼CAによる配送不能時、Keycloak管理APIが204でも対象BFFの旧セッションが有効なまま残ることを確認した。管理APIの応答のみを失効成功の判定にせず、対象BFFでの永続失効と旧セッション利用拒否まで確認する。配送未達・結果不明・BFF DB停止時は自動再送を前提にせず、保護業務APIでのIdP認証現行性確認で無効な旧認証を拒否し、確認不能時は失敗閉塞とする（現行性確認の具体契約・結合試験は後続）。鍵rotation・旧鍵保持期限は運用設計とテストを行う。署名/issuer/aud/期限/token種別/scope/role検証、BFF→Springは対象access tokenのみ、Spring間はclient credentials（固有権限）。匿名機能も用途限定。顧客主体の所有権と業務状態はAPIで検証し、公開URL上で見えないことを認可の代用にしない。

## 5. データ分離と非同期（両環境）

- [#15](PRODUCT_PRICE_TAX_INVENTORY.md) PostgreSQL 17 ネイティブ一方向論理replication：共通商品・SKU・税分類/税率等の承認済みpublicationだけ。原価は別tableでpublication対象外。subscriberを信頼運用主体とし、EC runtimeのmaster接続・replication権限・レプリカ書込を拒否。列制限を悪意あるsubscriberに対する境界とみなさない。prodではEC DB→商品DBのreplication用ネットワーク経路/限定roleのみ許可し、監視/運用権限を分離。RDSの [logical replication](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/CHAP_PostgreSQL.Replication.Logical.html) パラメータ、slot、WAL保持容量とfailover後slot/再同期を検証。初回同期readyとheartbeat/版水位により古い/欠落商品・税率で注文しない。許容遅延は業務承認後設定。基幹の原価参照は用途限定REST、過去版固定、欠損で計上保留とDLT。
- [CORE_SALES_EVENTS](CORE_SALES_EVENTS.md)：EC売上/返品/成立/取消のOutboxと業務TX原子性、Kafkaのat-least-onceと注文キー/sequence、独立core/point consumer group、冪等ID/業務キー・順序記録まで同じDB TX、有限retry後group専用DLT、手動リプレイ監査（payload/id不変）。ack≠計上完了。生PII/原価値を不要にイベントやログへ入れない。prodは3 AZ RF3/minISR2、acks=all、TLSを強制。Kafka topic/保持/partition/ACLを構成コード化し、producerは業務topic、各consumerは必要topic/groupと自身のDLTだけ、replayは認可済み専用権限。MSK IAMとアプリの互換は検証ゲート。
- 模擬PSPは内部Spring・専用DB、EC Application Port経由、固定mock instrumentと期限付き検証tokenのみ。カード番号/CVCをUI・ログ・DBに受け付けず、実課金・カード会社通信なし。PSP結果不明時は同一試行照会/復旧し二重決済を防ぐ。
- 画像・原本PDFは EC 専用 private storage、prod S3 Block Public Access、TLS/KMS、prefix/IAM分離、versioning、改変不可保持（Object Lock/保持期間は業務法務要件と整合後選定）。証憑の認可されたBFF取得と原本不変、返品・訂正の追記方針を守る。バックアップやrestoreでマスク済みPIIを復活させない。

## 6. prod：設計のみの独立した本番型構成

```mermaid
flowchart LR
  U[顧客・許可スタッフ] --> W[Route53 / ACM / WAF / 公開ALB]
  subgraph V[東京 VPC / 3 AZ]
    L[公開ALB subnet / AZ分散]
    subgraph E[Private application subnets]
      B[4 BFF / ECS Fargate / 各2+ task]
      K[Keycloak / 異なる2AZ以上へ分散]
      S[7 Spring / ECS Fargate / 各2+ task]
      J[Private service discovery / 内部認証入口]
    end
    subgraph D[Isolated data subnets]
      P[(8 RDS物理DB基盤 / Multi-AZ)]
      Q[(MSK 3 AZ)]
    end
    N[NAT各AZ / VPC endpoint]
    L --> B
    L --> K
    B --> J
    J --> S
    J --> K
    B --> P
    K --> P
    S --> P
    S --> Q
    J --> N
  end
  W --> L
  S --> O[(Private S3 / KMS)]
```

論理図。公開ALBは1台を指し、Route53/ACM/WAFがその前段/関連設定。ブラウザ入口のTLSはALBで終端し、ターゲットへの暗号化・証明書検証方法は詳細設計。private application subnetsにpublic IPなし、private RDS/MSKはpublic access無効。ALBはBFF4つとIdPの許可済み対象のみ、Spring target group公開なし。DB/Kafka: SGを接続元serviceごとに限定。Service ConnectのTLSと内部DNS、受信元SG、sidecarのCPU/RAMを計上し、内部TLS/固定私設接続名を検証する。NATは障害を閉じ込めるためAZ毎、S3 Gateway endpoint＋ECR/api,dkr,Logs,Secrets等Interface endpointはトラフィック/可用性と費用で選定。NATを除去する場合はprivate DNS/SMTP/外部依存全到達を試験する。

- 12 ECS serviceをAZ分散（原則各2task以上、Keycloakのクラスタ/外部DB/キャッシュ・session同期を検証）。Auto ScalingはCPU/RAM、ALB request/latency、Kafka lag等用途ごと。DBは8独立RDS PostgreSQL Multi-AZ deployment（インスタンス＋standbyを標準案、read replica付きMulti-AZ DB clusterは要求から選択）、バックアップ/負荷/変更単位を物理分離。アプリ側pool接続枯渇・failoverの再接続、DNS/TLS・migration所有者制御を試験。MSK Standard KRaft 3 AZ/m7g系候補、storage/partition/topic設定、monitoring、必要なproducerの冪等設定。
- IAM：別AWS account/role（prodとdevのcredential・state・KMS・ECR/DB権限交差なし）。CIはOIDC短期credentialで、build/deploy/terraform plan/apply各権限分離、prod apply権限は今回付与しない。task execution roleは画像取得/ログ等、task roleは各サービス必要なS3/KMS/MSK/Secretsだけ、adminやワイルドカード禁止。Secrets Managerで固有DB/runtime・OIDC・暗号鍵、rotationは接続更新と鍵世代試験を伴う。平文秘密をGit、イメージ、TF state、計画ログ、環境表示へ出さない。秘密の値をTerraformで生成/注入してstateに残す設計を避け、参照IDを使用する。
- 可観測性：CloudWatch/ECS/ALB/WAF/RDS/MSK metrics、構造化ログ、correlation ID、CloudTrail監査。Outbox長期未送信・最古時刻、consumer lag/DLT最古、論理replication lag/slot WAL、RDS接続/空容量/CPU、BFF refresh・復旧ゲート、PSP結果不明、ALB 5xx/p95、鍵/期限等のアラーム。通知先と担当・ランブックがセット。PII・token・カード・原価を不要に記録しない。retentionと監査アクセスは業務/運用要件承認後確定。
- 障害/DR：AZ障害時task再分散、RDS failover、MSK broker喪失時の処理継続/失敗閉塞を試験。DB PITRと暗号化snapshot、private objectのversion/必要な別リージョンcopy、環境再構築。独立DB/イベントの整合点を復旧runbookで定義し、Outbox、processed IDs、offset、DLT、PSP結果、原本、退会/マスク記録を突合後に注文受付。multi-AZはバックアップやリージョンDRの代替でない。仮目標：単一AZ障害で可用性維持、DB復旧RPO≤15分/RTO≤4h、リージョン障害RPO≤24h/RTO≤24h（保証値ではなく運用要件・復旧演習で承認）。リージョン復旧方式/追加費用未定。
- Release/rollback：ECR immutable digest・SBOM/脆弱性検査、本番想定のECS rolling/blue-green候補、health/readiness、最低タスク数、deployment circuit breaker；段階公開、エラー/遅延で旧digestへ戻す。DB migrationはexpand/contract、旧版互換・先行テスト/バックアップ、不可逆schema変更はアプリrollbackだけで戻せないため別承認・前進修正/restore手順。Kafka schema後方互換・Consumer先行、replayで整合確認。IaC drift・差分・IAM/公開境界レビュー、削除保護、監査ログを維持する。

## 7. 費用比較（USD、税・為替・割引/無料枠なし）

照会日 2026-12-31 JST。東京を候補、実稼働・課金はなし。Hは作成から削除完了までの課金時間（作成待ち・停止を含む）とし、月730時間とする。

### dev：公式Lightsail公表価格

[公式 bundle 表](https://docs.aws.amazon.com/lightsail/latest/userguide/amazon-lightsail-bundles.html) と [価格ページ](https://aws.amazon.com/lightsail/pricing/) の Linux General Purpose 公表月額。東京での正確なoffering/時間単価（bundle ID、課金丸め、転送割当）はアカウント操作なしのため未確認。時間単価を月額/730で近似（請求額保証なし）。[課金FAQ](https://docs.aws.amazon.com/lightsail/latest/userguide/amazon-lightsail-frequently-asked-questions-faq-billing-and-account-management.html) によれば停止中も削除まで課金される。

| VM | 公表月額 | 2h | 4h | 6h | 常設730h |
| --- | ---: | ---: | ---: | ---: | ---: |
| 32GB/8vCPU public IPv4 第一候補 | 164 | 0.45 | 0.90 | 1.35 | 164 |
| 16GB/4vCPU public IPv4 条件付き | 84 | 0.23 | 0.46 | 0.69 | 84 |
| 32GB/8vCPU IPv6-only 条件付き | 160 | 0.44 | 0.88 | 1.32 | 160 |

これは**VMのみ**。SSD640GB/IPv4/転送割当はbundle内（地域別・超過条件を再確認）。ALB/NAT/RDS/MSKはdev第一候補に作成しない。ログはローカル容量制限を設定し外部CloudWatch送付なしを基準、snapshotなし（合成seed再作成）。保持レジストリ・state・DNSは別。たとえばsnapshot10GBを通月保持すると0.50USD、追加disk10GBは1USD/月（[公式FAQ](https://docs.aws.amazon.com/lightsail/latest/userguide/amazon-lightsail-frequently-asked-questions-faq-billing-and-account-management.html)）；未割当static IPv4は保持時追加請求（公式FAQ参照）。既存ドメイン・Cloudflareの必要プランとAccess人数、DNSの新規契約・移管費は未確定。[Tunnel 構成](https://developers.cloudflare.com/tunnel/configuration/) と [ドメイン条件](https://developers.cloudflare.com/tunnel/get-started/) に従い別承認。paid plan不要と断定しない。外部image pull、転送超過、S3/レジストリ、retention、秘密管理、監視、DNSを加算する。既存の個人ブログのドメイン/ゾーン変更はしない。

### prod：コストモデル（常設型、参考試算）

旧案（2026-12-28東京 [旧公式価格表に基づく見積](https://github.com/netakiryosuke/retail-commerce-platform/blob/16a7d01dbe3760db5c298ab2e3b3dc4201f67184/docs/AWS_DEPLOYMENT.md)）の単価を**過去の比較係数**として再利用し、現構想の最小モデルへ置き換える。今回公開Webで[公式Fargate](https://aws.amazon.com/fargate/pricing/)、[RDS](https://aws.amazon.com/rds/postgresql/pricing/)、[MSK](https://aws.amazon.com/msk/pricing/) の課金項目を確認したが、東京最新CSVの数値は取得できなかった。したがって以下は現時点の確定価格ではない。実測サイズ・Multi-AZ SKU・現行東京単価はIaC詳細設計時に公式価格表/Calculatorで再計算する。単価間の費用比較用であり予算上限ではない。

| 主要項目 | 仮数量と730h換算 |
| --- | --- |
| [Fargate 東京](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonECS/current/ap-northeast-1/index.csv) | Spring 7×2task×(1 vCPU/3GB)、BFF 4×2×(0.5/2)、Keycloak 2×(1/3)、計24task=20vCPU/64GB。旧x86単価で (20×0.05056+64×0.00553)×730 = $996.54。標準一時容量内、sidecar込みの仮設定 |
| [RDS 東京](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonRDS/current/ap-northeast-1/index.csv) | 8物理基盤、Multi-AZ。単純比較の便宜上は旧Single-AZ t4g.medium/40GBを2台分相当として 8×2×(0.101×730+40×0.138) = $1,268.00。**Multi-AZ実SKUの料金ではない**。本番個別クラス選択、I/O・容量・backupを追加 |
| [MSK 東京](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonMSK/current/ap-northeast-1/index.csv) | 3×m7g.large、100GB/broker、旧係数3×(0.2635×730+100×0.12) = $613.07 |
| [ALB 東京](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSELB/current/ap-northeast-1/index.csv) | 1公開、仮1LCU、3AZ/IPv4各1、(0.0243+0.008+3×0.005)×730 = $34.53。内部入口として専用ALB追加なら別の時間/LCU（privateなのでpublic IPv4なし） |
| [NAT/IPv4 東京](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonEC2/current/ap-northeast-1/index.csv) | 各AZ NAT+IPv4を3台、旧係数3×(0.062+0.005)×730=$146.73、100GB処理×0.062=$6.20 |
| [VPC endpoint](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonVPC/current/ap-northeast-1/index.csv) | 4 interface service×3AZ、旧係数12×0.014×730=$122.64＋100GB×0.01=$1。S3 Gatewayは固定費なし。NAT併用時は二重に固定費 |
| [CloudWatch](https://aws.amazon.com/cloudwatch/pricing/)、[Secrets](https://aws.amazon.com/secrets-manager/pricing/)、[ECR](https://aws.amazon.com/ecr/pricing/)、[S3](https://aws.amazon.com/s3/pricing/)、[Route53](https://aws.amazon.com/route53/pricing/)、[WAF](https://aws.amazon.com/waf/pricing/)、[KMS](https://aws.amazon.com/kms/pricing/) | ログ取込/保管/検索・アラーム・メトリクス、固有secret/鍵数とリクエスト、各画像digest retained GB、証憑/バックアップ容量・API数、ゾーン/問合せ、ACL/ルール/request、KMS key/requestを運用要件で計上 |
| [Data Transfer](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSDataTransfer/current/ap-northeast-1/index.csv) | インターネット送信、AZ間の課金対象双方向、必要DR転送。実量・無料枠は未確定 |

主要費用のみ約$3,189/月（上表仮係数、加算未確定項目除外、現行価格保証なし）。devはVMだけなら$0.90/4hだが、方式・SLA・負荷・データ量は同等でないため単純性能比較しない。RDS backup/snapshot、DR、運用負担、通信、監視、WAF、Secrets、KMS、DNS/ECR/S3の保持費用を実際の詳細設計・最新公式価格で追加する。旧ECS共用RDS＋T3 MSKの20h/730h比較値（また4h約$7）は3BFF・旧要件であり採用見積ではない。

### MSK実機試験：別Issue候補

LightsailのままMSKへつなぐために公開brokerは作成しない。短時間のMSK学習のみ、通常EC2（同一VPC/private AZ）+ ComposeとMSK Standard m7g.large 2AZ/2brokerを別検証として比較する。RF2/minISR2で片系停止時に停止し、prod同等HAではない。旧東京係数0.2635/ broker-hourだけなら2/4/6hで$1.05/$2.11/$3.16にEBS/接続経路/EC2/IPv4/転送/ログ・課金時間を加える。作成・削除所要が枠を超える可能性を含め、最新単価と最小課金条件は未確認。[MSK Kafka版](https://docs.aws.amazon.com/msk/latest/developerguide/supported-kafka-versions.html)、[brokerサイズ](https://docs.aws.amazon.com/msk/latest/developerguide/broker-instance-sizes.html) によるKRaft/m7g・東京新規作成可否を再確認。T3をKafka4系互換として見積らない。ARM64 image/JRE/Next native依存、IAM client plugin/認証、TLS、用途別権限、並列再接続、produce/consume/replay、削除を実測。Lightsail dev第一候補や本番IaCを変えず、実機試験の資源と料金は別途承認。

## 8. Terraform・運用・撤収（後続Issue）

候補ディレクトリ：

```text
infra/
  local/                 # ローカル既存方針
  terraform/
    environments/dev/    # Lightsail、必要な限定入口/設定
    environments/prod/   # VPC、ECS、RDS、MSK、ALB等（applyしない）
    modules/             # 実際に共有可能な共通module、環境固有module
```

- 独立root/backend/state/role/account、provider version/lockfile、変数schema、digest、設定・migration・realm定義、合成seed、Kafka topicとDB role/replicationの初期化順序を固定。共有stateや「既存個人資源を取り込む」構成は禁止。stateを暗号化・lock・アクセス制限、作成権限と削除保護を環境単位で設計する。秘密管理とstateの初期ブートストラップは別承認対象。
- CI は fmt/validate、module unit/静的Cloud security検査、IAM/公開allowlist・secret/state・resource destruction review、provider schema、必要なoffline/mock planとレビュー（現AWS認証なし）。provider backend実接続、prod apply、課金操作はこのIssueで不可。実機テストはdev実装Issueで承認後に実施。設計完了を「Terraformが動作済み」と表現しない。
- dev実行前：ローカルE2E合格、対象アカウント/リージョン/日時/1回と月額の予算上限/公開範囲/データ保持/撤収担当を明示承認。Budgets 50/80/100%通知、期限タグ、事前の削除予約と人による確認（集計遅延、強制上限ではない）。実験は合成データ限定、SSHやDNS/Tunnelも別承認。
- dev撤収：入口を閉じる。新規業務停止、Outbox/consumer/DLT/請求結果を確認。合成seedで再建可能ならsnapshotなしでVM/付属disk削除、独立disk・snapshot・未解放静的IP、DNS/Tunnelのroute/credential、レジストリ古いimage、S3 version/state/log、保管秘密を環境タグとstateに基づき点検。単にstop/Compose downでは課金停止しない。必要保持物だけ期限・担当・費用を承認。VM削除は対象state/リソースIDと明示削除計画レビュー後。請求反映後はサービス/リージョン別確認、残存があれば担当解消まで追跡。MSK試験ならbroker/EBS、EC2/EBS、endpoint/ALB/NAT/EIP/ENI、RDS自動backup・snapshot・停止7日後自動起動等も確認。復旧は空環境から同じdigest/seedでE2E、保持復元は他環境へ分離して整合確認。
- prod IaCは後続独立Issue、運用/障害/DR/rollbackのrunbookとレビューを伴う。実稼働はしない。費用算定に使う数量をIaC変数と照合する。

## 9. 受入試験と未決事項

| 試験 | 合格条件 |
| --- | --- |
| 公開境界 | 外部から未知host/path/method、encoded path/区切り違い、偽forwarded header、直接IP/IPv6、IdP管理・不要Realm、Spring全API/DB/Kafka/SMTP/storageへの到達拒否、対象API副作用なし |
| 認証 | 顧客・3管理App各login/logout、verify-email、issuer/discovery/JWKS固定・鍵更新、別realm/audience拒否、staff MFA/role・他人資源拒否・CSRF。並列token更新、store停止、BCLと復旧で旧世代再認証必須・sid/subの宛先厳密性。実Keycloak→HTTPS BFFで未信頼CA・配送不能・DB停止を再現し、管理API204のみでは成功とせず対象BFF永続失効・旧セッション拒否まで照合。未達時は保護業務APIのIdP現行性確認による旧認証拒否・確認不能時の失敗閉塞を結合試験（具体契約は後続） |
| DB/replication | 専用role以外CONNECT・書込拒否、ECからmaster/原価アクセス拒否、初回同期と遅延/停止/復帰、WAL容量、同期欠損時販売拒否、別DB復元の整合性 |
| Kafka | 出荷/基幹/point、重複・順序欠落・DLT移送失敗・手動replay、元event/業務キーで二重計上なし。broker再起動、consumer再開、用途外topic/group拒否 |
| 購買E2E | 合成会員・商品→在庫予約→模擬決済→出荷→基幹/point→証憑→部分/全返品→純売上/point整合。PSP timeout/結果不明・同一試行復旧 |
| 容量/費用/撤収 | cold/warm起動、通常/並列/障害、メモリ/CPU/接続/応答・disk・ログ、起動から削除まで計測。残存資源と請求照合、同じ版で再現 |
| prod設計/IaC | 環境独立、各サービスSG・IAM/secret境界、複数AZ、DB/Kafka可用性、DR・バックアップ/復元・rollback・ログ監視、CI静的検証。prod実配備なしのためfailover/復旧実機は未検証として記録 |

**合意済み構想**：dev Lightsail32/単一Compose・公式JVM Kafka、短時間と削除、prod独立IaC・ECS/RDS/MSK・applyなし。**設計候補/要承認**：東京確定、32/16実測、VM配備の課金時間・予算、公開ドメイン/Tunnel・staff接続元、実際のBFF/OIDC path列挙、TLS/秘密配布、DB replication許容lag、prod SLO/RPO/RTO/各基盤スペック/retention・DR/証憑保護、総額、MSK別試験の採否。基幹BFF追加との整合確認をPOレビュー対象とする。課金・アカウント設定・DNS変更・applyは本文で承認されたことにはならない。
