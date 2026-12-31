# 顧客 member.read 発行・現行性のローカル検証候補

対象: #115 の本人照会 [GET /members/{memberId}](../../../../docs/api/member/get-member.md)（`member-api` audience、`member.read`）、#190 の顧客Auth.js（[authorization設定](../../../../apps/storefront/src/lib/auth/authjs/auth-config.ts)、[実token検証](../../../../apps/storefront/src/lib/auth/keycloak/keycloak-tokens.ts)）、#31 の本人照会候補。

現在の#190は `storefront` confidential client、customer Realm、authorization code + PKCE S256/state/nonce、`scope=openid email` を要求する。access tokenのaudienceは `member-api`、azpは `storefront`、RS256署名、Bearer typeを検証する。#115は本人照会に `member.read` 権限を要求するが、現行リポジトリに本番用Realm/Client Scopeの確定構成はない。したがって **この差分は本番の権限付与方針を確定せず、ローカルの最小検証fixtureだけを生成する。** #31が欠落scopeを403にすることは変更しない。

## 最小の試験用設定

| 項目 | fixtureの設定 |
| --- | --- |
| Client | `storefront`、confidential、standard flowのみ、PKCE S256必須、redirectは1件のloopback callback |
| Client Scope | `member.read` をこのclientだけのdefault client scopeとして割当（Realm全体のdefaultにはしない） |
| Token scope | `include.in.token.scope=true`（負例はfalse） |
| Audience mapper | `oidc-audience-mapper`、`included.custom.audience=member-api`、access tokenのみ。ID tokenへ追加しない |
| その他のscope | Keycloak組込 `basic` と `email` だけを明示的に割当。optional scopeなし |
| 禁止 | direct access grant、implicit flow、service account、full scope、スタッフ/M2M/登録/編集/退会の権限追加 |

Keycloakの[Client Scopeのdefault/optional割当](https://www.keycloak.org/docs/latest/server_admin/index.html)と[Audience Protocol Mapperの設定項目](https://www.keycloak.org/admin-api/protocol-mappers)に基づく。default client scopeにした理由は、既存の `openid email` 認可要求を変えずに対象access tokenのscopeを検証できるため。**本番でこのscopeをdefaultにするか、optionalにしてAuth.jsから明示要求するかは別の設定レビューで決める。** URL変更などで権限を自己申告できる経路や、既存scope検証を緩和する経路は追加しない。Scope付与は本人会員の存在・本人所有権・現在資格を意味せず、未登録または他人は会員APIで拒否される。

## 使い捨てKeycloakへの設定

ネットワーク操作を行わない生成スクリプトが、本人所有0700の親ディレクトリ内に新しい非公開fixtureディレクトリを作り、Keycloak Admin REST形式の4つのimport断片を0600で出力する。クライアントsecretとユーザーpasswordは毎回ローカルで乱数生成し、標準出力・リポジトリに出さない。メールは合成 `example.test`、実ユーザーや実資格情報は使わない。

```bash
# 自分だけが使用する既存0700ディレクトリを作成してから実行する。
# コールバックportは使い捨てfixture用に確保したloopback portを指定する。
umask 077
mkdir -p "$HOME/private-keycloak-fixtures"
python3 infra/local/keycloak/customer-member-read/generate_fixture.py \
  "$HOME/private-keycloak-fixtures" http://127.0.0.1:3100

# 負例は別の新規Keycloak instance/DBへ設定する（同じRealmを上書きしない）。
python3 infra/local/keycloak/customer-member-read/generate_fixture.py \
  "$HOME/private-keycloak-fixtures" http://127.0.0.1:3100 --without-member-read
```

以下は生成先内のファイル。すべて隔離した試験環境専用である。

- `realm.json`: 新規customer Realm（表示名の乱数markerで自分のfixtureを確認する）
- `member-read-scope.json`: 専用scopeとaccess-token audience mapper
- `storefront-client.json`: 目的client専用のscope割当とランダムsecret
- `customer-user.json`: 合成・確認済みfixtureユーザーとランダムpassword。メール配送/本人確認フロー自体は別の試験とする

Keycloak 26.8.4 を #205 の検証済み配布物の専用コピー、使い捨てDB、独立したfixture CA/SAN IP:127.0.0.1 のTLS証明書で起動する。`--http-enabled=false --http-host=127.0.0.1 --https-port=<private-port> --hostname=https://127.0.0.1:<private-port> --https-certificate-file=<fixture-cert> --https-certificate-key-file=<fixture-key> --health-enabled=false --metrics-enabled=false` を指定し、起動した本人のPID・全listenerがloopbackのみであること・CA検証付きHTTPS接続を確認する。未検証のブラウザ/CLI trustやTLS無効化は使用しない。既存のRealm/DB/ユーザーを編集しない。管理資格情報は試験専用の新規ローカルadminとし、実環境への接続を禁止する。Admin Consoleまたは[Admin CLI](https://www.keycloak.org/docs/latest/server_admin/index.html#admin-cli)（毎回専用の非公開CLI設定、接続先は確認済みloopback）で順に適用する:

1. 空のinstanceに `realm.json` から新規Realmを作成し、表示名のmarkerを照合する。既存Realmがあれば中止する。
2. 新規customer Realmの組込scope `basic` / `email` が存在することを確認する。持込の独自sub/sid/auth_time/email mapperを作らない。
3. `member-read-scope.json` をclient scopeとして作成する。Realmのdefault/optional scope一覧に `member.read` を追加しない。
4. `storefront-client.json` をclientとして作成する。effective default scopesが `basic`, `email`, `member.read`、optionalなし、default actor/audience mapperが他にないことを確認する。Realm初期値が混入していれば設定を照合して除く。既存他clientへのscope設定は行わない。
5. `customer-user.json` を合成ユーザーとして作成する。管理/サービス権限を付与しない。scope evaluationでもaccess tokenだけに期待audienceが付くことを確認する。評価表示は実token試験の代替ではない。

この4ファイルはRealm一括上書き用のexportではない。組込scopeの作成と検査を新規Realmで先に済ませるために、別々の作成操作にしている。実環境の設定管理や管理画面での実ユーザー操作は対象外。

## 実署名・現在資格の試験

`apps/storefront/test/member-read-keycloak.probe.ts` は通常のunit testには組み込まない。既存[KeycloakTokens](../../../../apps/storefront/src/lib/auth/keycloak/keycloak-tokens.ts)を使用し、実Keycloakからauthorization codeを取得し、実署名ID/access tokenを検証する。固定fixtureのloopback callbackを一時的にlistenし、#190と同じ認可要求（openid email, prompt=login, PKCE S256, state/nonce）でログインする。token交換、UserInfo、会員APIへの秘密値を含むHTTPは直接loopbackに接続し、redirectを追わない。callback、token、secret、UserInfo raw JSONをログに載せない。

事前に `apps/storefront` の既存固定依存を用意する。#215 exact 02b521210c7444dd15799b1846de94c4a5ce21ae を親とする本候補の `MemberReadFixtureServerTest` は、既存実サービスをテスト境界でloopback起動し、実IdPのissuerと合成fixture subjectから既存登録サービスを経由して本人会員を準備する。通常のproduction起動や通常のUTでは有効化しない。

### Guarded PostgreSQL と実HTTP server

[#205の隔離手順](../../validation/README.md) のPostgreSQL部分を使用し、新規PG17.12の専用data directory、ランダムな48hex SCRAM password/marker、TCP 127.0.0.1専用port、role `member_read_fixture`、DB `member_read_test` に置き換える。各psqlで同じ認証済接続内の実data_directory、role、DB名、port/addressを照合した場合だけCREATE DATABASEおよび次のmarker作成を行う。共有DBでは実行しない。次のブロックは #205 のDB生成後、同一照合が成功した新規DB接続の条件分岐内だけで実行する。markerはpsql `\\getenv marker MEMBER_READ_FIXTURE_DB_TOKEN` で環境変数から取得し値を表示しない。

```sql
BEGIN;
CREATE SCHEMA fixture_control;
CREATE TABLE fixture_control.fixture_markers (marker VARCHAR(48) NOT NULL);
INSERT INTO fixture_control.fixture_markers VALUES (:'marker');
COMMIT;
```

Javaテスト用DataSourceはすべての物理接続（Flyway含む）で、読み取り専用TX内のDB名・current/session user・server address/port・public schema・data_directory・marker表/namespace所有者・単一markerを照合後にだけ接続を提供する。通常の自動DataSourceに実DB URLを渡さない。

テスト開始前に専用の0700 control directoryを新規作成する。次の環境変数は生成済みfixtureの実値だけを設定し、共有サービスの接続値や実credentialを使わない。TLS truststoreはfixture CAだけを追加した専用truststoreを用い、JDKのTLS検証を無効化しない。

- MEMBER_READ_FIXTURE_TEST=true、MEMBER_READ_FIXTURE_ISSUER=https://127.0.0.1:<port>/realms/customer、MEMBER_READ_FIXTURE_SUBJECT=作成済み合成userの実subject
- MEMBER_READ_FIXTURE_DB_URL=jdbc:postgresql://127.0.0.1:<port>/member_read_test、MEMBER_READ_FIXTURE_DB_PASSWORD、MEMBER_READ_FIXTURE_DB_TOKEN、MEMBER_READ_FIXTURE_DB_PORT、MEMBER_READ_FIXTURE_DB_DATA_DIR=専用実絶対path
- MEMBER_READ_FIXTURE_CONTROL_DIR=今回だけの0700絶対path

既存JDK25とMaven wrapperで `-Dtest=MemberReadFixtureServerTest test` を実行する（fixture専用truststoreをJVM起動時に明示）。 `member-ready` の2行は検証済みサービスのloopback originと実memberId。probe終了後、当該private control directory内の `member-stop` を作りサーバを停止する。サーバテスト自身は外部probeの成功を保証しない。probeの終了statusと個別PASSを別に記録する。終了後は #205の所有PID/開始時刻/実listener確認と有限停止を使い、停止が不明な場合はdata directoryを残す。

```bash
# 例: 同じloopback fixture用の生成ファイルだけを参照。secret自体は表示しない。
export STOREFRONT_KEYCLOAK_CLIENT_SECRET="$(python3 -c \
  'import json,sys; print(json.load(open(sys.argv[1]))["secret"])' \
  "$fixture/storefront-client.json")"
export MEMBER_READ_FIXTURE_CA="$fixture/ca.pem"
export NODE_EXTRA_CA_CERTS="$MEMBER_READ_FIXTURE_CA"
# Nodeの環境proxyを有効にしない。専用browserにも同じfixture CAを信頼させる。
cd apps/storefront
node --conditions=react-server test/member-read-keycloak.probe.ts \
  https://127.0.0.1:8180/realms/customer http://127.0.0.1:3100 \
  "$fixture_member_origin" "$fixture_member_id" logout
unset STOREFRONT_KEYCLOAK_CLIENT_SECRET
```

1. 表示されたfixture認可URLを専用ブラウザで開き、生成された合成ユーザーで本当にログインする。code callbackはprobe自身が受け付けるため、このportで同時にBFFを起動しない。probeは#190のtoken verifierを使用するが、Auth.jsのCookie/DB session flow全体を代替しない。
2. 正例でaccess tokenの実署名、期待audience/azp、`scope=openid email member.read`（順不同、余計なscopeなし）、nonce、現在UserInfoのsub/email_verified、一致する本人会員の200を確認する。
3. `logout` の試験では、表示された案内に従い、同じ使い捨てKeycloakの合成ユーザーのセッションだけを管理画面からlogoutする。別の新規ログインで `disabled` を実行し、合成ユーザーをenabled=falseにする。どちらもその操作の結果確認後にprobeでdoneと入力する。
4. まだ有効期限内の同じaccess tokenで実UserInfoが401/403、#31が403となりPIIを返さないことを確認する。単なるJWT期限切れを現在性確認の成功に数えない。logout試験で旧sessionに対するUserInfoが成功するなら、#31のUserInfo方式を安全と判断せず原因/代替を設計レビューへ返す。ネットワーク不通を無効主体と誤認しない。
5. 別新規Realmの `--without-member-read` 負例fixtureでmodeを `missing-scope` に変更する。署名、issuer、同じaudience/azp、現在UserInfoが正しくてもscopeにmember.readがないtokenで会員APIが403となりPIIを出さないことを確認する。
6. 正例で401未認証/改ざん署名、404他人、422非正規UUIDを確認する。別の正例instanceでmode unavailableを使い、まだ有効なtokenのまま所有が確認できた使い捨てIdPだけを停止して503を確認する。全エラーは最新#222の7項目、type/status/code、UUIDv4 instanceと独立相関ID、問題media type、401固定Bearer、会員情報非露出を確認する。
7. さらに正例fixtureでprobeを停止した後、同じcallback originを使用して実#190のBFFログインを起動する。既存の認可要求 `openid email` のままで実token検証とセッション生成が成功するか、ブラウザHTML/RSC/Cookie/server応答に生tokenが出ないか、既存backchannel/logoutに退行がないかを別途検証する。probe自身はbackchannel受信やAuth.js sessionを検証したとは扱わない。

現在は**fixture/config・実通信による検証手順の候補**のみ。実Keycloak上でscopeが期待通り発行されること、UserInfoが無効/失効済み主体を拒絶すること、#31での実会員照会、#190の実セッション連携はすべて実行してから証跡を残す。シミュレートしたtokenや署名を省略したclaimで成功扱いにしない。
