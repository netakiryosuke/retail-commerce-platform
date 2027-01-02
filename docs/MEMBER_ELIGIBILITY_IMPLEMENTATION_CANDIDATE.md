# #33 UC12b 会員資格照会の実装準備候補

正本: [会員詳細設計](MEMBER_API_ERD_USECASES.md) UC12b、[API](api/member/get-eligibility.md)、[M2M共通認証契約](ARCHITECTURE.md)。実装準備であり、HTTP契約は変更しない。

- MemberApplicationService.lookupEligibility(UUID) → MemberEligibility（memberId、purchaseAllowed、pointEarnAllowed、pointRedeemAllowed、memberVersion）。会員・認証対応・退会調整を同一REPEATABLE READの会員DB読取TXで確認し、IdP現在値を照合する。仮会員は購入/付与可、本会員は利用も可。退会調整中・無効主体は全不可、照合不能は失敗。DBへ資格を重複保存しない。資格付与は現行sealed型の仮・本会員を網羅switchで明示し、将来WITHDRAWN subtypeを追加した際にはコンパイル時に分岐の対応を要求する。
- 現在の本人照会は顧客tokenのuserinfoで現在資格を検証するが、M2M資格照会には顧客tokenがない。機械tokenをuserinfoに渡すことや、そのscopeから顧客の本人資格を推測することは不可。対象issuer/subjectに結び付いた最新の有効・確認済状態を安全に取得する外部Portの候補を定義した。照会不能はIdentityUnavailableException、明確な無効/未確認のみfalseとする。
- 退会調整の正本を読み取るRepository、IdP現在資格Portとも現状は未配備。欠落時は無条件に失敗し、会員DBから資格付与を推測しない。退会済みDomain/DB復元、PREPARING/ABORTINGの実Repository、認証対応解除後の退会済み版の取得は退会側の実装と統合して検証する。インターフェースは可逆な候補。
- Method Securityは検証済みmember専用機械認証型かつ既存のEC/point用途別scopeを要求する。認証型を生成する実decoder/adapterは未実装。#285で承認済みの認証規則に加え、member-internal用の個別client ID・固定sub・適正scope割当、実Keycloak発行トークンでの検証、IdP顧客資格照会の最小権限/設定を別途確定する。既存顧客本人照会は変更しない。HTTP routeを追加せず、既存securityのdenyAllを維持。
- 資格結果は瞬間の読取結果であって注文受付の競合防止ロックではない。#16/#33ではEC側MemberTradeGateが正本であり、外部引当/決済の前にEC側同一行ロックで購入受付を永続確保する。会員DBからEC DBへ直接接続しない。
