# #74 模擬PSP変更操作の共通実装前提（PO判断案・未承認）

**PL（Dot）設計検討用。コード・API・UC署名・ERD/DDL・既存業務ルールを変更する指示ではない。** 根拠：[#74](https://github.com/netakiryosuke/retail-commerce-platform/issues/74)、[PSP詳細設計 §2/4/5](PSP_API_ERD_USECASES.md)、[M2M境界 #284/#285](PSP_M2M_SECURITY_PROPOSAL.md)、[注文決済 #16](ORDER_PAYMENT_SHIPMENT.md) と #299 会員実装前提（[会員詳細設計の冪等結果](MEMBER_API_ERD_USECASES.md)）。照合時 main `8276be2b943ea3cf661250f356529ae2010e9b21`。対象はUC11/08/13と後続UC16の共通前提。最初は新規IDを生成しないUC11取消を推奨する。現行Domain・Repository・操作記録の一意制約を再利用し、秘密・予定結果を外部公開しない。

## 判断1：冪等キー・正規化要求のダイジェスト

現 `psp_operations` は `(merchant_id, operation, key_hash)` PK、`(merchant_id, operation, result_ref)` UNIQUE、`key_hash/input_hash` は64桁小文字16進、`result_ref` は認可済み結果取引ID、`created_at` を受理TXで固定する。一方、具体的なキー/要求ダイジェストの符号化・鍵の契約は未確定（verification token_digestのSHA-256とは別）。

**推奨：#299と同様、専用秘密鍵による HMAC-SHA-256。** PSPの生キーには任意文字列、UC08には短期秘密確認tokenが含まれ得る。非鍵付きSHA-256より辞書照合・他システムとの突合を減らせる。会員・PSP確認token・認証鍵とは分離したPSP操作専用鍵を信頼された環境の秘密管理から取得し、全インスタンスで同一鍵を使用する。外部入力のhashを信用せず、ASが実際の業務引数と認証済みmerchantから算出を要求し、暗号・秘密管理はInfrastructure境界に閉じる。Controller/HTTP/JSON/鍵をDomainに持たせない。

- format v1の用途ラベル（KEY / INPUT）とmerchant/operationを明確に分離して結合。KEYには元Idempotency-Keyを文字列のまま、INPUTには型付き元業務引数だけを固定順に含める。同じmerchant/operation/keyでのみ照合し、他merchant・別操作と衝突させない。KEYとINPUTは別ラベルで同一意味にしない。HMAC結果の32byteを小文字hex64として既存列に保存。
- 文字列は正しいUnicodeのUTF-8バイト長と値（NUL/不正サロゲート等の既存拒否、trim/NFC/大小文字変換なし）、UUIDは固定16byte、金額は固定幅の正整数JPY、enum/currencyは固定タグ。用途・format・フィールド順・整数のbyte orderを実装前に固定し、連結の曖昧さ・異なる入力の同化を防ぐ。UC11: authorizationId、UC08: paymentCustomerId/paymentMethodId/merchantAttemptId/amount/currency/元verificationToken、UC13: authorizationId/amount/currency、UC16: captureId/merchantRefundReference/amount/currency。UC16は後続の既存承認済み入力のみ、未実装操作名/列追加は別作業。生確認tokenはHMAC計算時だけ使用し、既存token照合方式は変更しない。サーバー生成ID、受理時刻、mock profileや予定結果は要求指紋に入れず初回決定を永続値から再取得する。
- 同一キー・同じ元入力は認可/対象照合後に既存操作を再取得し、予定の再選択/別ID/時刻更新/再消費を行わない。同じキーの別入力は全操作で既存409。同じ操作のキーが別対象へ並行競合してPK制約に抵触した場合も全部rollbackし、既存競合意味を維持する。元取引別の判断は既存UCの粒度に従い、次の範囲で処理する。受理未確定を成功扱いしない。
  - UC11/13：元Authorization行をロックして状態/期限/未確定操作を再照合、一与信一取消・一captureと排他を維持。同じ元取引・同じ操作の別キーは409（別キーで追加操作を開始しない）。子取引と操作記録を同一TXで保存する。
  - UC08：merchant＋merchantAttemptIdの一意性を維持し同試行の別キー再実行を拒否。認可済みの顧客・手段/確認の所属・ACTIVE・有効期限・未消費を既存TX/ロックで照合し、初回受理時の確認消費・Authorization・操作記録を同一TXで保存。まだ生成されていないAuthorizationをロックする前提にしない。既存同キー再送では消費済み確認も同じ結果を再取得し、再消費しない。
  - UC16：merchant＋merchantRefundReferenceを一返金操作の単位とし、同一refの別キー再実行や異なる入力を拒否。元Capture行ロック下で累積の確定返金＋結果未確定予約額・上限を照合し、固定返金結果/枠/操作記録を同一TXで保存する。異なる正当なrefの複数部分返金は許可され、明確失敗後にECが新refを永続化して再試行する既存契約も維持する。元Captureが同じという理由だけで拒否せず、結果不明のまま新キー/refを起こさない。
- PSP操作記録に現状は鍵版・期限列がなく、会員#299の7日保持やその鍵ローテーションをPSPへ転用しない。既存操作記録が必要な限り専用鍵を持続的かつ安全に保持し、鍵ローテーションの設計なしに上書きしない。鍵欠損/不正・期待鍵と不一致を検出した実行環境では変更操作をfail closed（read-onlyの既存認可は変えない）。起動時の鍵長/設定検証だけでは誤った正長鍵を検出できないため、既存DBと鍵の対応をデプロイ前に独立した秘密管理上の不変キー版/環境割当記録で照合する（変更可能なaliasを連続性証拠にしない）。既存DBと鍵の対応が初回導入時から保証されない、不一致・鍵喪失・照合不能の場合は変更操作を有効化しない。失われた鍵を新鍵で代替して過去の冪等キーを見落とさない。無停止/複数世代鍵ローテーション、鍵版列や永続的な鍵連続性証拠の追加、既存記録保持期限/移行は別PO判断（本案にDDL変更なし）。
- 受入：公開テスト専用の固定 synthetic key、各用途について正確な入力bytesとHMAC hexの固定vector、補助文字・境界・順序・別値/別操作/別merchant/別key、通常再送・同時競合・再起動・鍵欠損/不一致、ログ/例外/DBへ生キー・生token・秘密非露出を確認する。実秘密・実カードはvectorに使用しない。

代案は非鍵付きSHA-256 + 同じ厳密な符号化（秘密運用は不要だが生入力照合値の漏えい時に辞書突合可能）。両方式を混在させず、保存前にPOが方式と鍵運用を選択する。

## 判断2：通常結果と検証専用mock profile

**推奨：** 通常実行は承認済み既知fixtureで決定的な結果（与信は許可fixture成功、MOCK_DECLINEは拒否、受理条件を満たす取消/capture/返金は成功）を選択する。既存不変条件による状態/期限/金額拒否は別であり、無条件成功にはしない。期限切れ取消不要は既存Domainの確定結果に従う。成功/拒否の時刻はサーバーClock（既存PGマイクロ秒精度）から初回受理TXで一度固定する。与信の有効期間の具体値（既存7日候補）、UC19発行鍵/確認token方式・新規ID採番具体実装は別の承認/設計項目で、本案で確定しない。

検証限定の固定profileはテスト専用アダプタ/beanで選択し、顧客・EC通常APIのbody/header、token claims、任意merchant指定から結果を選ばない。通常起動の構成には任意制御を持たせず、対象が合成・専有テストに限定された構成でのみ有効。一般実行でテスト用profileが指定された場合、未知profile/不正期間/不可能な結果組合せや共有環境との混用は起動/変更処理をfail closed。テスト用設定の環境境界・利用可能値は実装前に固定する。

| 既存の試験目的 | 固定結果・障害の置き場所 |
|---|---|
| 通常・明確拒否 | 初回受理で既存許可outcome/failureCodeとeffectiveAtを固定。拒否用fixtureの与信は成功にしない。失敗コードを新設しない |
| 遅延確定 | 合成テストの固定Clock・明示的な正の遅延から最初の受理時にeffectiveAtを固定。PENDING→確定は保存済み値だけで評価、再送/再起動/構成変更で結果・期限・受理時刻を変えない |
| 受理前接続失敗 | テストのHTTP/通信境界で受理前に失敗を再現し、取引・操作記録を成功として作らない |
| 確定後応答喪失 | 同様にcommit後の応答をテスト境界で失い、既存同一キーで同じ取引を再取得可能にする。DB commit前に成功を返さない |

正常業務状態/認可/HTTPのエラー分類、既存のGET副作用なし・現在時刻における実効評価・次回変更TXで確定履歴保存を維持する。予定結果、遅延、予定時刻・将来失敗コード、テストprofileは公開APIから操作・参照させない。PENDING時のfailureCodeはnull、確定済み失敗の許可されたfailureCodeは既存の認可済み応答契約どおりに返す。profile選択は新規受理時だけで、リプレイ時の選択器呼出しを禁止する。試験は固定Clockで境界前/ちょうど/後、期限を跨ぐcaptureの受理時刻、同一キー再取得、並行capture/void、意図的な構成変更後再送、失敗rollbackを実PG含め確認する（実課金なし）。

**PO判断依頼：** 1) #299と同型の用途分離HMAC・鍵継続性を採用するか。2) 通常決定的結果＋隔離テスト専用profileと失敗時fail closedでよいか。合意後に固定符号化/vectorとprofile境界を設計確定しUC11から実装する。未承認の期間・採番/新依存・token発行・API/DDL変更は本案で許可しない。
