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

Keycloak 26.8.4 を専用の使い捨てDB/展開コピーで起動し、listenerがloopbackだけであることと自分が起動したPIDを確認する。既存のRealm/DB/ユーザーを編集しない。管理資格情報は試験専用の新規ローカルadminとし、実環境への接続を禁止する。Admin Consoleまたは[Admin CLI](https://www.keycloak.org/docs/latest/server_admin/index.html#admin-cli)（毎回専用の非公開CLI設定、接続先は確認済みloopback）で順に適用する:

1. 空のinstanceに `realm.json` から新規Realmを作成し、表示名のmarkerを照合する。既存Realmがあれば中止する。
2. 新規customer Realmの組込scope `basic` / `email` が存在することを確認する。持込の独自sub/sid/auth_time/email mapperを作らない。
3. `member-read-scope.json` をclient scopeとして作成する。Realmのdefault/optional scope一覧に `member.read` を追加しない。
4. `storefront-client.json` をclientとして作成する。effective default scopesが `basic`, `email`, `member.read`、optionalなし、default actor/audience mapperが他にないことを確認する。Realm初期値が混入していれば設定を照合して除く。既存他clientへのscope設定は行わない。
5. `customer-user.json` を合成ユーザーとして作成する。管理/サービス権限を付与しない。scope evaluationでもaccess tokenだけに期待audienceが付くことを確認する。評価表示は実token試験の代替ではない。

この4ファイルはRealm一括上書き用のexportではない。組込scopeの作成と検査を新規Realmで先に済ませるために、別々の作成操作にしている。実環境の設定管理や管理画面での実ユーザー操作は対象外。

## 実署名・現在資格の試験

`apps/storefront/test/member-read-keycloak.probe.ts` は通常のunit testには組み込まない。既存[KeycloakTokens](../../../../apps/storefront/src/lib/auth/keycloak/keycloak-tokens.ts)を使用し、実Keycloakからauthorization codeを取得し、実署名ID/access tokenを検証する。固定fixtureのloopback callbackを一時的にlistenし、#190と同じ認可要求（openid email, prompt=login, PKCE S256, state/nonce）でログインする。token交換、UserInfo、会員APIへの秘密値を含むHTTPは直接loopbackに接続し、redirectを追わない。callback、token、secret、UserInfo raw JSONをログに載せない。

事前に `apps/storefront` の既存固定依存を用意する。#31の候補をそのまま別のloopbackポートで起動し、専用テストDBに **実IdPのissuerと永続化済みfixtureユーザーのsubject** に対応するMemberを既存登録サービスのテスト境界で作る（実会員DBや本番の資格情報を使わない）。memberIdはそのfixture結果から取得する。他のsubjectを本文に渡して認可する方法にしない。#31候補の実際の依存/マイグレーション/承認がまだ揃っていない場合は起動・試験を保留する。

```bash
# 例: 同じloopback fixture用の生成ファイルだけを参照。secret自体は表示しない。
export STOREFRONT_KEYCLOAK_CLIENT_SECRET="$(python3 -c \
  'import json,sys; print(json.load(open(sys.argv[1]))["secret"])' \
  "$fixture/storefront-client.json")"
cd apps/storefront
node --conditions=react-server test/member-read-keycloak.probe.ts \
  http://127.0.0.1:8180/realms/customer http://127.0.0.1:3100 \
  http://127.0.0.1:18081 "$fixture_member_id" logout
unset STOREFRONT_KEYCLOAK_CLIENT_SECRET
```

1. 表示されたfixture認可URLを専用ブラウザで開き、生成された合成ユーザーで本当にログインする。code callbackはprobe自身が受け付けるため、このportで同時にBFFを起動しない。probeは#190のtoken verifierを使用するが、Auth.jsのCookie/DB session flow全体を代替しない。
2. 正例でaccess tokenの実署名、期待audience/azp、`scope=openid email member.read`（順不同、余計なscopeなし）、nonce、現在UserInfoのsub/email_verified、一致する本人会員の200を確認する。
3. `logout` の試験では、表示された案内に従い、同じ使い捨てKeycloakの合成ユーザーのセッションだけを管理画面からlogoutする。別の新規ログインで `disabled` を実行し、合成ユーザーをenabled=falseにする。どちらもその操作の結果確認後にprobeでdoneと入力する。
4. まだ有効期限内の同じaccess tokenで実UserInfoが401/403、#31が403となりPIIを返さないことを確認する。単なるJWT期限切れを現在性確認の成功に数えない。logout試験で旧sessionに対するUserInfoが成功するなら、#31のUserInfo方式を安全と判断せず原因/代替を設計レビューへ返す。ネットワーク不通を無効主体と誤認しない。
5. 別新規Realmの `--without-member-read` 負例fixtureでmodeを `missing-scope` に変更する。署名、issuer、同じaudience/azp、現在UserInfoが正しくてもscopeにmember.readがないtokenで会員APIが403となりPIIを出さないことを確認する。
6. さらに正例fixtureでprobeを停止した後、同じcallback originを使用して実#190のBFFログインを起動する。既存の認可要求 `openid email` のままで実token検証とセッション生成が成功するか、ブラウザHTML/RSC/Cookie/server応答に生tokenが出ないか、既存backchannel/logoutに退行がないかを別途検証する。probe自身はbackchannel受信やAuth.js sessionを検証したとは扱わない。

現在は**fixture/config・実通信による検証手順の候補**のみ。実Keycloak上でscopeが期待通り発行されること、UserInfoが無効/失効済み主体を拒絶すること、#31での実会員照会、#190の実セッション連携はすべて実行してから証跡を残す。シミュレートしたtokenや署名を省略したclaimで成功扱いにしない。
