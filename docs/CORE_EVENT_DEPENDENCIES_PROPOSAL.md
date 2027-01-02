# #110 基幹の受信・原価参照に必要な依存候補

PO承認前の候補。#497の実装とは分離し、POM・HTTPの閉域化・ライブラリの互換性検証だけを扱う。

| 依存 | バージョン | 用途・根拠 |
|---|---|---|
| org.springframework.kafka:spring-kafka | Boot 4.2.1 BOM | ECと同じKafkaクライアント・listener/ack/DLT。まだlistenerを登録しない。 |
| org.springframework.boot:spring-boot-starter-security-oauth2-client | Boot 4.2.1 BOM | 商品原価API (#116、#285) のclient_credentials。ブラウザログインやHTTP計上APIを作らない。 |
| com.github.f4b6a3:uuid-creator | 6.1.1 | 会員基盤 #277/#286 と同一のUUIDv7生成ライブラリ。基幹POMの承認は別途必要。 |
| com.networknt:json-schema-validator | 3.0.9 | 共有Draft 2020-12 schemaを標準機能で検証する。Java 17以上/Jackson 3系、2026-11-03リリース。JSONのみのためYAMLモジュールを除外。 |

[Spring Boot starter一覧](https://docs.spring.io/spring-boot/4.1/reference/using/build-systems.html)、[Networknt 3.0.9](https://github.com/networknt/json-schema-validator/releases/tag/3.0.9)、[同版POM](https://github.com/networknt/json-schema-validator/blob/3.0.9/pom.xml)。Networkntの上流POMはJackson 3.1.8、RFC3339用itu 1.17.0を使用。実際のBOM解決版・Vulnerability scan・共有fixture検証をCIで確認する（独自のJackson version overrideは入れない）。

OAuth2 ClientによりSpring Securityが導入されるため、既存Inventory基盤と同じhealth GET公開・内部ERROR dispatch以外denyAll、RFC9457、stateless、ログイン無効の境界を設定。Smokeではhealth UP/DOWN・DB回復を維持し、未認証のroot/非公開Actuatorは401を確認する。既存MVC framework error試験は既存Inventory同様の限定テスト専用filter chainで維持する。

未実装: Kafka受口/再配信・DLT、schema parsing・strict UTF-8/重複キー/正本UUID/Kafka key照合、原価Port adapter・OAuth2 client registration、UUID生成adapter。実資格情報なし。イベントschema、DB、Harness例外台帳は変更しない。POM指紋の実測、個別PO承認、独立レビュー・全CIを満たすまでmerge不可。
