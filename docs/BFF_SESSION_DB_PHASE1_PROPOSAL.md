# BFF認証セッションDB 制約整備の段階分割案（#147）

対象 main `a4833547c7c8056ea93260cdb63c13ead6a421c0`。[#147](https://github.com/netakiryosuke/retail-commerce-platform/issues/147) ／ [既存候補設計（#159）](BFF_SESSION_DB_CONSTRAINTS.md)。
#159はPO承認済みの候補設計であり、個々の未実測上限の採用承認ではない。本書は先行実装範囲をPOに確認する提案であり、DDL・API・認証実装は変更しない。

## Phase 1：命名と既存生成値の型・形式のみ

| 対象 | 後続物理設計 |
|---|---|
| singleton表 `auth_session_gate` | `auth_session_gates` へデータ保持のRENAME |
| `auth_sessions.reference_hash` | VARCHAR(64)、ASCII小文字16進64桁 |
| `auth_logout_events.jti_hash` / `event_hash` | VARCHAR(64)、ASCII小文字16進64桁 |

- #132の複数形・有界文字列規約と、現行 [TokenVault](../apps/storefront/src/lib/auth/session/token-vault.ts) / [SessionStore](../apps/storefront/src/lib/auth/session/session-store.ts) のSHA-256 lowercase hex出力に限定する。CHECKはASCII固定の照合（C collation等）と長さを明示し、既存PK/NULL/一意性を維持する。生のreference/jtiは保存しない。
- issuer、subject、identity_session、key_id、encrypted_tokensは現状の型・値・認証入口を維持する。BCLのフォーム上限、sid/sub/jti受理範囲、ログアウトの主体照合、token形式は変更しない。
- 旧001〜004は書き換えず、次の追加migrationで行う。新規初期化・既存004からの更新・現行運用スクリプト・全ゲート参照・各BFFで使用する共有認証コードと試験を同期する。顧客と従業員（#37）の専用DB/Role/鍵/Realm/Cookie分離は維持し、未実装のスタッフ認証契約をこの変更で確定しない。
- 外部入口遮断、旧BFF停止、既存closeによる受付停止後、同一の排他トランザクションロック（48130,1）下で全既存行の形式・長さ不一致件数を検査する。1件でも不一致なら失敗し、既存受付を勝手に再開しない。十分な事前検証なしの型キャスト、切捨て、整形、再ハッシュ、行削除は禁止する。
- RENAME、型変更、CHECK、索引・ACL確認を一つの移行トランザクションで行う。singleton行・epoch・authenticated_after・server_started_at、期限/世代/refresh_claim等の全制約とデータ、所有者・アプリ権限を維持する。ゲートの再生成や初期化をしない。
- 旧暗号文・key_idはbyte同一を維持し、再暗号化しない。有効で復号すべき行と旧鍵fixtureのみ復号を確認する。既存失効・復旧による失効行はgeneration増加により現AADで復号不可が正常であり、旧参照拒否・暗号文の同一性を確認する。
- 旧BFF混在なし。既存recover契約どおり、受付再開と全旧session失効・refresh取消・epoch増加・単調なauthenticated_afterを同一TXに維持する。旧epoch未観測BFFの復旧後再起動、進行中認可の終了、旧state/PKCE破棄、IdPとの時計差5秒以内、復旧下限を厳密に超える新auth_timeを確認する。移行時の再認証を事前に運用合意し、新規ログイン・旧Cookie拒否を確認後に外部入口を再開する。

## Phase 2：適合性・サイズ・索引の実測後に別途PO承認

| 対象 | 根拠と未決事項 |
|---|---|
| 両表issuer、session.subject | #141/#151/#197の会員契約は255コードポイント・必須非空白。現行BFF認証入口の上限は未実装。認証構成・既存値・実IdPに照らした上限導入は別途確認。 |
| sid、BCL subject/jti | BCLでは1〜1024 UTF-16単位を現行維持。空白だけの値は現行BCLで有効になり得るため、会員の非空白制約に合わせて狭めない。login sid上限は未確定。 |
| key_id | 現構成v1（2文字）は最大値ではない。#159の128は候補であり、ローテーション対象・旧鍵の許容範囲を確定する。 |
| encrypted_tokens | UTF-8 JSON bundle + nonce12 + tag16 のpaddingなしbase64url。64KiBのbundle→87,419 ASCII byteは計算例で、実上限ではない。個別token、HTTP応答、bundleの各上限は実測後に承認。現状TEXT保持。 |

- #30はKeycloak 26.8.4/PG17.12/HTTPS等の認証・失効回帰証跡あり。ただしtoken最大長を証明していない。テストID・設定のみで、実tokenの値でなくbyte数、UTF-16数、コードポイント数を計測する。BCLの16,384byteフォーム制約をlogin/refreshの応答容量と混同しない。
- PG17.12の現行B-tree複合索引（issuer/sid、issuer/subject、BCL issuer/subject/issued_at）で非圧縮可能なUTF-8の既存受理境界を実測する。1024 UTF-16単位は最大3072byteとなり得る。登録失敗により有効な失効通知を失う場合は、ハッシュ候補索引＋元文字列完全一致の別設計をPOレビューし、受理範囲を縮めない。
- 既存実行環境にPG/Keycloakの隔離fixtureがないため今回の実測は未実施。候補上限の即時適用や無条件TEXT置換は行わない。

## Phase 1 承認後の受入条件

- 新規・既存004→追加migrationを専用PG17.12で検証し、hash63/64/65・大文字/非16進・末尾空白等、異常行での全体rollbackと旧値保持を確認。全表件数/照合値/暗号文のbyte同一性、全索引・CHECK・PK・所有者・ACLを比較し、機密値は出力しない。
- TSの型検査・単体・CI、実DBで並列refresh・BCL（sidのみ/subのみ/両方/欠落/不一致/再送）・フェイルクローズ・復旧世代・認証時刻境界を回帰確認する。実Keycloak/HTTPSでログイン・Cookie・失効を確認し、#30の既存受入を維持する。#37の共有適用は分離とMFA契約を損なわず、専用fixtureで検証する。
- 上記Phase 1の範囲をPO承認後にのみ実装し、重要認証変更として独立レビュー・公式レビュー（既存合意済み代替条件のみ例外）・全CI・POレビューを通す。Phase 2は上限・索引測定と具体設計承認へ進み、#147を継続する。
