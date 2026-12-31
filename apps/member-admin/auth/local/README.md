# ローカル専用スタッフ Realm 検証設定（#37）

この fixture は Keycloak **26.8.4** の新規使い捨て環境専用です。顧客 Realm、既存スタッフ Realm、実ユーザー、AWS にはインポートしません。会員管理 Web の認証ルート・セッションストアはまだ未接続であり、fixture の存在は MFA の実機合格を意味しません。

## 再現準備

1. 使い捨て Keycloak プロセスを用意し、管理面・HTTP ポートはループバックにだけバインドする。既存データを持たないことを確認したうえで `staff-realm.json` を新規 Realm として import する（既存 Realm を上書きしない）。
2. `local-member-reader`、`local-member-withdrawal`、`local-staff-no-member-role` は合成テストユーザー。資格情報を含めていないため、ローカル管理面から各ユーザーに異なる使い捨てパスワードを設定する。OTP の登録も実際の初回ログインで行い、登録後は別の新規ブラウザセッションで再認証する。client secret は実行時のローカル Keycloak から取得し、テストプロセスだけへ渡す。パスワード・OTP seed・トークン・secret をソース、チャット、ログに残さない。
3. callback は `https://localhost:3444/api/auth/callback/keycloak`、logout 後は `https://localhost:3444/` のみ。試験で OIDC リクエストを行う場合は同一の固定 HTTPS 入口、PKCE S256/state/nonce、`scope=openid`、`acr_values=2` を使用する。顧客用ブラウザ試験と同時起動する場合はポートだけでなくホストを分離する（顧客側に同じ localhost の固定 callback がある場合、別の一時構成とする）。本番用 callback/ホストを設定しない。
4. 本候補の BFF には実ログイン・Back-channel logout ルートがないため、実ブラウザから BFF への接続や Back-channel logout URL の登録は後続作業とする。検証者が使う独立した一時 OIDC callback ハーネスで発行済みトークンを検証できる。成功後はプロセス・一時 DB・資格情報を廃棄する。

## 実装根拠と確認範囲

- Realm と client の Browser Flow は `member-admin browser`。Cookie/外部 IdP 等の代替認証は設けない。専用 LoA 2 conditional subflow の Required executions としてパスワードフォーム・OTP フォームを実行し、client の最低・既定 ACR を `2`、Realm の ACR と LoA の対応を `2 → 2` とする。LoA max age は 0（再認証時に再利用しない）とする。
- Keycloak 26.8.4 の [ConditionalLoaAuthenticator](https://github.com/keycloak/keycloak/blob/26.8.4/services/src/main/java/org/keycloak/authentication/authenticators/conditional/ConditionalLoaAuthenticator.java) は親フロー成功後に認証レベルを記録する。組み込み `acr` client scope の mapper は達成した LoA を claim 化する。組み込み `basic` scope は認証セッションの `auth_time` と `sub` を ID・access token に付与する（[OIDCLoginProtocolFactory](https://github.com/keycloak/keycloak/blob/26.8.4/services/src/main/java/org/keycloak/protocol/oidc/OIDCLoginProtocolFactory.java)）。
- [AmrProtocolMapper](https://github.com/keycloak/keycloak/blob/26.8.4/services/src/main/java/org/keycloak/protocol/oidc/mappers/AmrProtocolMapper.java) は実行時間付きの成功済み認証 executions から [AmrUtils](https://github.com/keycloak/keycloak/blob/26.8.4/services/src/main/java/org/keycloak/protocol/oidc/utils/AmrUtils.java) により有効な reference を解決する。設定キーは `default.reference.value`、`default.reference.maxAge`（[Constants](https://github.com/keycloak/keycloak/blob/26.8.4/server-spi-private/src/main/java/org/keycloak/models/Constants.java)）。実パスワード execution に pwd、実 OTP execution に otp を付け、300 秒以内を本試験の認証証拠としている。固定 claim mapper は使わない。これは本番の MFA 有効期間決定ではない。期限を超えた refresh で証拠が欠ける場合は BFF 側の拒否を維持する。
- `member-admin` は confidential、Standard Flow 専用・PKCE S256。別 client の roles、汎用 role scope、offline_access、顧客 Realm を流用しない。`member-admin-api` はリソース client としてのみ設定し、access token にだけ専用 audience と、スコープ済みの client roles を付ける。ID token へ API audience/roles を付けない。組み込み basic/acr 以外の default scope と optional scope は明示的に空けている。

## 未実施の実機受入（後続）

- 再認証で正しいパスワード＋OTP を入力し、署名検証済み ID/access token の `acr=2`、`amr` の pwd/otp、`auth_time`、sub/sid、専用 issuer/audience/azp、role/scope が揃ったことを確認する。初回 OTP 登録画面への到達や認可コード発行だけでは合格にしない。
- 誤パスワード、誤 OTP、OTP 未登録・中断、弱い ACR 要求、古い認証証拠、Direct Grant、Implicit、client credentials、別 callback を拒否すること。no-role ユーザーには認証済みでも会員管理権限を与えない。顧客 Realm・EC 管理 client・別 audience のトークンを BFF が拒否すること。
- 実 Keycloak の import／発行 claim／実 OTP 成功、二重ホストの Cookie 分離、専用セッション DB、refresh・失効・保護 API の現行性、BCL の実配信は未検証。JSON構造の単体検査は実証を代替しない。これらの検証まで保護画面や実データへのアクセスを有効化しない。
