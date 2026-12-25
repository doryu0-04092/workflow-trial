# 処理の設計書: 経費の申請と承認

言葉の意味は、[用語集](../glossary.md)にまとめる。
この資料は、仕様の資料で決めた動きを受けて、中の処理の進め方と守りの作りを決める。部品の置き方は[システム構成図](architecture.md)、データの表は[テーブル定義書](tables.md)にまとめる。

## プログラムの分け方

層ごとに分ける。

| 分け方 | 受け持ち |
|---|---|
| コントローラー | HTTP の受け渡し（入力の形の確認、サービスの呼び出し、応答の形）だけ。権限の判断は書かない |
| サービス | 業務ルール、申請の状態の移り変わり、知らせの流れ、トランザクション（まとめて成功か失敗にする単位） |
| リポジトリ | データの読み書きだけ |
| エンティティ | データベースの表の形 |
| 受け渡し用のクラス | API の入力と応答の形。エンティティは、そのまま入力や応答に使わない |
| 外の仕組み（メール送信） | メール送信の約束（インターフェース）と、Resend を呼ぶ部品。サービスは約束だけに頼る |
| 設定 | Spring Security などの設定と、起動のときの呼び出し |

- 呼ぶ向きは、コントローラー → サービス → リポジトリ の一方向だけにする。この向きは、層の依存を確かめるテストで確かめる。
- 置き場所と呼んでよい先は、下の表のとおりで、これも層の依存を確かめるテストで確かめる。パッケージは `com.example.expense` の下である。起動のクラスは、パッケージの根に置く。

| 置き場所 | 中身 | アプリの中で呼んでよい先 |
|---|---|---|
| `controller` | 要求の受け口、エラーの応答 | `service`、`dto` |
| `service` | 業務ルール、トランザクション、操作の記録を書く部品 | `repository`、`entity`、`dto` |
| `repository` | データの読み書き（約束だけ） | `entity` |
| `entity` | 表の形 | なし |
| `dto` | 受け渡しの形 | なし |
| `config` | Spring Security などの設定、起動のときの登録の呼び出し | `service`、`dto` |
| `tool` | パスワードをハッシュにする手元の道具 | `config`（照合の部品の設定を同じにするため） |

- 表を作る道具は Flyway とする。データを読み書きする部品は MyBatis とし、`repository` は MyBatis のインターフェース（約束だけ）にする。
- SQL は、MyBatis の注釈に直接書く。足りないときは、XML のファイルにする。値は `#{}` の差し込みの印で渡し、文字としてつなげない。`@SelectProvider` などの、Java の側で SQL の文字を作る書き方は使わない。
- ジョブの起動の入口と、起動のときの利用する人の登録の呼び出しは、コントローラーと同じ位置づけとする。サービスだけを呼び、リポジトリを直接呼ばない。
- ジョブは、サービスと同じアプリのまとまりを、起動のしかたを変えて使う形を考えている（使えるかは未確認）。
- テストでは、メール送信の約束を偽の部品に差し替え、本物のメールを送らない。

## 権限の判断の場所

### Spring Security の設定で確かめること

ログインしているか、役割が足りるかは、Spring Security の設定で確かめる。設定に挙げていない URL は、すべて拒む。

| 対象 | 使える人 |
|---|---|
| 画面のファイル（HTML・CSS・JavaScript。ファイルを1つずつか、置き場所を決めて挙げる） | だれでも |
| `POST /api/login` | だれでも（ログインなし） |
| `GET /api/csrf-token` | だれでも（ログインなし） |
| `POST /api/logout`、`GET /api/me` | ログインした人 |
| `POST /api/applications`、`GET /api/applications/mine` | 申請者 |
| `GET /api/applications/pending` | 承認者 |
| `GET /api/applications/{番号}` | 申請者、承認者 |
| `POST /api/applications/{番号}/approve`、`POST /api/applications/{番号}/reject` | 承認者 |
| 上のどれでもない URL | すべて拒む |

- ログインなしで使えるのは、画面のファイル、ログインの API、合言葉の API だけである。
- 部品が用意するログインの画面、ログアウトの URL などの既定の入口は、使わないようにする。

### サービスで確かめること

自分の申請か、申請中か、自分の申請でないかなどの業務ルールは、サービスで確かめる。

- 見える申請: 申請者の役割を持つ人の、自分の申請。または、承認者の役割を持つ人の、申請中の他人の申請。
- 詳細（API-7）: 申請がないか、見えないときは E-4。
- 承認と却下（API-8、API-9）: 申請がないか、見えないときは E-4。見えるが申請中でないときは E-5。見えるが自分の申請のときは E-6。そのあと、下の「同時に扱ったとき」の更新をする。
- 一覧（API-5、API-6）: 条件（自分の申請、申請中で自分の申請でないもの）に合うものだけを読む。
- 申請（API-4）: 申請者は、ログインしている人とする。入力からは受け取らない。

## エラーの出し方

[API 仕様書](../03-specification/api.md)のエラー（E-1〜E-8）が、そのとおりに返るようにする。確かめる順は、E-1、E-2、E-3、E-4、E-5、E-6 である。

| エラー | 出すところ |
|---|---|
| E-1 | Spring Security の偽の送信の確かめ。権限の確かめより前に行う |
| E-2 | ログインが要る URL にログインなしで来たとき。画面の移動（転送）ではなく、401 を返す |
| E-3 | Spring Security の役割の確かめ。E-1 とは、応答を分ける |
| E-4、E-5、E-6 | サービス。URL の番号が数として読めないときも E-4 とする |
| E-7 | コントローラーの入力の形の確かめと、サービスの値の確かめ。金額に小数や文字が来たときは、切り捨てたり読み替えたりせず E-7 とする |
| E-8 | ログインのサービス |

- エラーを返すときに、Spring Boot は内部で `/error` に処理を回すことがある。「挙げていない URL はすべて拒む」の設定がこれも拒むと、本来のエラーでなく 401 が返るおそれがある。内部で回した分だけを通し、外から `/error` を呼んだ場合は拒む。内部で回した分（`DispatcherType.ERROR`）だけを許可し、回し先は自分で作る（部品の既定のエラーの本文を使わない）。E-1〜E-8 と予期しないエラーがそのとおり返ることをテストする。

## ログイン

### 照合の進め方

ログインの名前がない、パスワードが違う、しばらくログインできない状態の、どれでも、照合にかかる時間と応答を同じにする。

1. ログインの名前が、無いか、空か、空白だけ（全角の空白を含む）なら E-7 とし、100文字を超えても E-7 とする。パスワードが無いか空文字なら E-7 とし、128文字を超えても E-7 とする。空白だけのパスワードは、そのまま照合する。どれも、失敗の回数に数えない。
2. パスワードの照合を行う。ログインの名前がないときも、偽のハッシュと照合する。Spring Security の `DaoAuthenticationProvider` は、この動きをする。公式の資料（[Password Storage](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html) の「Preventing Timing Attacks」）には、"invoke `PasswordEncoder#matches(CharSequence, String)` against a dummy, pre-encoded password even when the username cannot be found." とある。
3. ログインの名前があるときは、照合のあとで、利用する人の行を他の処理が変えられないように押さえて読み、ログインできない期限と失敗の回数を確かめて書き換える（下の「失敗の回数とログインできない期限」）。
4. 失敗は、理由にかかわらず、同じ E-8 の応答を返す。

### 照合の方式と、同時に行う数

- 照合には、Argon2id の照合の部品（`Argon2PasswordEncoder`）だけを使う。保存した値の先頭の印で方式を見分けて照合する仕組み（`DelegatingPasswordEncoder`）は使わない。`{noop}` の印が付いた値を、そのままの文字として照合してしまうためである。
- パスワードの照合を同時に行うのは、アプリの中で4件までにする。5件目からは、前の照合が終わるのを待つ。偽のハッシュとの照合も、同じ数に含める。
- Argon2id のメモリー（19 MiB）は、計算の間だけ使う。ただし、照合が同時に重なると、その分が足し算になる。4件までなら、約76 MiB である。
- ログインを大量に送られたときのメモリーを抑えるため、あわせて Cloud Run のサービスの台の数の上限を1台にする（[システム構成図](architecture.md)）。

- しばらくログインできない状態でも、パスワードの照合を行ってから、同じ失敗の応答を返す。期限の確かめを照合の前に置いて、応答を早めない。部品の「使えないアカウント」の仕組みは、照合との前後が公式の資料に書かれていないので使わず、照合のあとに自分で確かめる。
- 実装のときに、しばらくログインできない状態、ログインの名前がない、パスワードが違う、の3つで、応答が同じで、かかる時間に目立つ差がないかを確かめる（名前がないときは、行の書き換えがない分の差が残りうる）。

### 失敗の回数とログインできない期限

置き場所は、users の failed_login_count と locked_until である。

| 照合したときの状態 | すること |
|---|---|
| 期限内（locked_until が先の時刻） | 失敗の応答を返す。回数は増やさず、期限も延ばさない。正しいパスワードでもログインできない |
| 期限内でなく、パスワードが違う | 回数を1増やす。5になったら、期限を15分後にし、回数を0に戻す |
| 期限内でなく、パスワードが合う | 回数を0に戻し、期限を空にして、ログインする |

- 同時にたくさんの送信が来ても、行を押さえて1つずつ確かめるので、期限を決めたあとの送信は成功しない。
- 回数を0に戻すので、期限が過ぎたあとは、また続けて5回まで失敗できる。
- ほかの人がわざと失敗を重ねて、ログインできなくする嫌がらせは、仕様の段で決めたとおり受け入れる（社内の利用で、考えにくい）。

### ログインの状態

- 置き場所は、データベース（Spring Session JDBC の `SPRING_SESSION` と `SPRING_SESSION_ATTRIBUTES`）である。Cloud Run は台数が増減し、0台にもなるため、アプリの台の中には持たない（[請求の設定の手引き](https://docs.cloud.google.com/run/docs/configuring/billing-settings)に "service instances, which scale down after at most 15 minutes of idle time" とある）。合言葉（CSRF トークン）も、ログインの状態に持つ。
- 部品の説明（[JDBC の設定](https://docs.spring.io/spring-session/reference/configuration/jdbc.html)）には、"By default, the implementation uses `SPRING_SESSION` and `SPRING_SESSION_ATTRIBUTES` tables to store sessions." とある。
- ログインしたら、ログインの状態を新しく作り直す。ログインの前の状態と合言葉は、引き継がない。ログインの処理を自分で呼ぶので、受け口で、前の状態を消してから新しい状態と合言葉を作り、テストする。
- ログアウトしたら、ログインの状態を消す。
- 30分操作しなければ、ログインの状態を消す。ログインの前の状態も同じである。
- 期限が切れた状態を読み出したときに使わないことは、テストで確かめる。部品は時計を受け取らないので、テストでは今の時刻（`Instant.now`）を一時的に差し替えて、29分59秒と30分00秒を確かめる。
- ログインしてからの最長の時間は置かない。消すのは、ログアウトしたときと、30分操作しないときである。

### ログインの状態の保存の形

- 試運転では、部品（Spring Session JDBC）の初めの形のまま保存する。ログインの状態の中身を、Java の直列化（Java のものをバイトの並びに変える仕組み）で変えて、BYTEA の列に入れる。部品の説明（[JDBC の設定](https://docs.spring.io/spring-session/reference/configuration/jdbc.html)）には、"By default, Spring Session JDBC saves the session attributes values as an array of bytes"、"such array is result from the JDK Serialization of the attribute value." とある。
- 危険は、データベースの値を書き換えられると、読み戻すとき（直列化を元に戻すとき）に悪用されうることである。[OWASP の Deserialization Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Deserialization_Cheat_Sheet.html)には、"Filtering does not make arbitrary untrusted deserialization safe." とあり、"switching to a pure data format like JSON or XML, you lessen the chance" とある。Jackson（JSON を扱う部品）については "can be used safely as long as polymorphism is not used" とある。
- 試運転で受け入れる理由は、データベースに外からつなげるネットワークを登録せず、つなぐ役割を付けるのはアプリのサービスとジョブのアカウントだけであることである（Google Cloud のプロジェクトを管理する人の権限は、この決まりの外である）。保存するときの暗号化は、Cloud SQL が初めから行う（[Cloud SQL の暗号化の鍵の説明](https://docs.cloud.google.com/sql/docs/postgres/cmek) "By default, Cloud SQL for PostgreSQL encrypts customer content at rest."）。ただし、これはディスクの守りで、値の書き換えは防がない。
- 本番では、JSON にする。部品の説明の「Saving Session Attributes as JSON」の節は、列を JSONB にするやり方を示している。Spring Security の Jackson の対応（[Jackson の説明](https://docs.spring.io/spring-security/reference/features/integrations/jackson.html)）は、型の名前を確かめる仕組み（`PolymorphicTypeValidator`）を使う。同じ説明に "Jackson 2 support is still available but deprecated for removal" とある。部品の JSON の例は Jackson 2 で書かれていて、Jackson 3 でのやり方は読んだページに書かれていないので、本番で JSON にするときに確かめる。

### 期限が切れたログインの状態の片付け

- 期限が切れた行は、知らせ直しのジョブが消す。
- 部品は、既定ではアプリの中で片付けを動かす。同じ説明に "Spring Session JDBC executes a clean-up job every minute that deletes the expired sessions (and its attributes)." とある。アプリの中で時間ごとには動かさないので、この片付けは止める。
- 説明に書かれている止め方は、注釈で指定する方法（`Scheduled.CRON_DISABLED`）だけである。Spring Boot の設定 `spring.session.jdbc.cleanup-cron` に同じ値（`-`）を指定する。これで止まることと、30分の指定が効いていることは、テストで確かめる。

## 同時に扱ったとき

2人の承認者が同じ申請を同時に扱っても、決まるのは1回だけにする。

- 申請の更新は、「申請の番号が同じで、状態が申請中で、申請者が自分でないときだけ変える」という条件を付けて行う。
- 変わった件数が0なら、あとになった側である。E-4（「ない」）を返し、知らせは記録しない。

## 知らせと知らせ直し

### 承認・却下のときの流れ

1. **まとめて確定する。** 申請の更新（状態、扱った承認者、扱った日時）と、知らせ（未送信、送った回数0）の記録を、1つのトランザクションで確定する。どちらかだけが残ることはない。
2. **その場で1回送る。** 確定したあと、トランザクションの外で送る。送れても送れなくても、承認と却下は成立している。
3. **ほかの未送信の知らせも一緒に送る。** 次に送る時刻を過ぎた未送信の知らせを、古いものから5件まで送る（応答が遅くならないため）。残りは捨てず、未送信のまま残し、ジョブか、次にアプリがメールを送るときに送る。
4. **応答を返す。** 2と3で失敗があっても（送信の失敗も、記録の失敗も）、承認・却下の応答は 200 のままにする。失敗は、記録（ログ）に残す。

### ジョブの流れ

1. Cloud Scheduler が、10分ごとにジョブを起こす。
2. ジョブは、起動した時刻を基準にし、次に送る時刻がその時刻以前の未送信の知らせを、古いものから順に、すべて送る。数の上限は設けない。1回の実行で、同じ知らせは1回だけ送る。
3. 1件が送れなくても、次の知らせに進む。
4. 期限が切れたログインの状態を消して、終わる。

### 送った結果の記録

- 送る前には、印を付けない。送れたことを確かめてから、送信済みにする。
- 送れたとき: 送った回数を1増やし、状態を送信済みにし、次に送る時刻を空にする。
- 送れなかったとき（送れる数の上限を超えて拒まれた場合も含む）: 未送信の知らせだけを書き換える。送った回数を1増やし、7回になったら状態を「送れない」にする。7回より少なければ、次に送る時刻を決め直す。
- 回数の増やし方は、読んだ値に足すのではなく、書き換えの中で1増やす。送信済みの知らせは、送れなかった結果で上書きしない。
- ジョブとアプリが同じ知らせを同時に送り、2通届くことがある。これは受け入れる（[決定の記録 0003](../adr/0003-notification-retry.md)）。

### 次に送る時刻

- 次に送る時刻は、送ろうとした時刻（知らせを記録したときは、その時刻）より後の、最初の10分の区切り（毎時0分、10分など。ジョブを起こす時刻と同じ）にする。
- ちょうど10分後にすると、10分ごとに起きるジョブがわずかに早くて見送り、間隔が約20分になることがあるためである。
- そのため、最初の知らせ直しまでの間は、10分より短いことがある。
- 知らせ直しは6回までで、最初の1回と合わせて、合計7回送る。

### 知らせの中身

申請の金額と内容、結果（承認か却下か）、扱った承認者（表示の名前）、扱った日時を書く。送り先は、申請者のメールアドレス（users.email）である。本文は、文字だけの形式にする（内容に書かれた記号が、飾りやリンクの指定として扱われないように）。

## 利用する人の登録と最初のパスワード

### 一覧と登録

- 利用する人の一覧（ログインの名前、表示の名前、役割、メールアドレス、パスワードのハッシュ）は、Secret Manager に置く。
- アプリのサービスが起動するときに、一覧をデータベースに入れる。同じログインの名前がすでにあれば、入れない（書き換えもしない）。2つの台が同時に起動しても、重ならない。ジョブは、この登録をしない。
- 一覧が読めないか、形が崩れているときは、起動を止める。形の確かめは、項目が欠けていない、ログインの名前が一覧の中で重ならない、役割が1つ以上ある、ハッシュが決めた方式（Argon2id）の形で、設定の値が決めた値（m=19456、t=2、p=1）である、などである。
- 起動を止めるときの記録には、一覧の中身を書かない（何番目のどの項目かだけを書く）。部品が出すエラーの文に中身の一部が含まれることがあるので、そのまま書かない。
- 一覧は JSON の並びで、1人分は `loginName`、`displayName`、`roles`（`APPLICANT`、`APPROVER` の並び）、`email`、`passwordHash` を持つ。環境変数 `APP_USERS_JSON` で渡し、設定のファイルには書かない。値の中の `${...}` は、置き換えずにそのまま使う。
- 項目の確かめでは、空と、空白だけ（全角の空白を含む）を認めない。ログインの名前は、100文字まで（コードポイントの数）で、前後に空白がないものとする。
- メールアドレスは、Jakarta Bean Validation の `@Email` に、254文字までであることと、改行などの制御文字がないことを足して確かめる。254 の根拠は、[RFC 5321](https://www.rfc-editor.org/rfc/rfc5321) の 4.5.3.1.3（経路は、区切りの記号を含めて256オクテットまで）と、[RFC 3696 の訂正 1690](https://www.rfc-editor.org/errata/eid1690)（山かっこの2文字を引いて、アドレスは254まで）である。表の列は `text` のままとし、上限はこの確かめで守る。
- ログインの名前と表示の名前は、別の列にする。画面と知らせに出すのは、表示の名前だけにする。

### 最初のパスワード

- 管理する人が手元で作る。人ごとに違う、推測しにくい値にする。
- ハッシュにしてから一覧に書く。ハッシュにする道具（`tool` の `PasswordHashTool`）は、パスワードを引数でなく標準入力から読む。端末から動かしたときは画面に表示せず、端末でないときは UTF-8 の1行を読む。出すのはハッシュだけで、空のパスワードと128文字を超えるパスワードは拒む。組み立てたあと、次のように動かす: `java -Dloader.main=com.example.expense.tool.PasswordHashTool -cp target/expense-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher`
- 利用する人には、管理する人が直接渡す。
- そのままのパスワードは、リポジトリにも資料にも、秘密の置き場所にも残さない。
- 方式は Argon2id である（[決定の記録 0004](../adr/0004-password-hashing.md)）。ソルトは16バイト、出力は32バイトとする。根拠は、Spring Security の `Argon2PasswordEncoder` の説明（`defaultsForSpringSecurity_v5_8`）の "a salt length of 16 bytes, a hash length of 32 bytes" と同じ値であることである。

## 値

| 決めること | 値 | 根拠 |
|---|---|---|
| ログインの失敗 | 続けて5回で、15分ログインできない。成功したら回数を0に戻す。ログインできない間の失敗は回数に数えない（期限を延ばさない） | 根拠なし（試運転の値） |
| しばらく操作しないとき | 30分でログインの状態を消す | [OWASP の Session Management Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html) の「低リスクのアプリで15〜30分」とする要約による。元の文では確かめていない |
| 知らせ直し | 10分ごと、6回まで（最初の1回と合わせて合計7回） | 根拠なし（試運転の値） |
| パスワードの照合を同時に行う数 | アプリの中で4件まで。超えた分は待つ | 根拠なし（試運転の値） |
| Cloud Run のサービスの台の数の上限 | 1台 | 根拠なし（試運転の値） |
| ログインしてからの最長の時間 | 置かない（30分操作しないときだけ消す） | 根拠なし（試運転の決定） |
| 金額の上限 | 1,000,000円 | 根拠なし（試運転の値） |
| 内容の長さの上限 | 200文字 | 根拠なし（試運転の値） |
| アプリが一緒に送る数の上限 | 5件（ジョブは数の上限なしで、すべて送る）。残りは捨てない | 根拠なし（試運転の値） |

## 守りの作り

### Cookie と暗号化した通信

- ログインの状態の Cookie に、HttpOnly（画面のプログラムから読めない）、Secure（暗号化した通信でだけ送る）、SameSite=Lax を指定する。Secure は、通信の見分けによらず、常に付ける指定にする。Cookie を作るのは Spring Session の部品なので、部品が使う Cookie の書き方（`CookieSerializer`）を設定のクラスで用意して指定する。
- HSTS（以後は暗号化した通信だけを使わせる指定）を使う。
- Cloud Run は、手前の仕組みで暗号化を外してアプリに渡す（[コンテナの決まり](https://docs.cloud.google.com/run/docs/container-contract) "TLS is terminated by Cloud Run for HTTPS and gRPC, and then requests are proxied as HTTP/1 or gRPC to the container without TLS."）。Spring Security は、"the HSTS header is injected only into HTTPS responses."（[守りのヘッダー](https://docs.spring.io/spring-security/reference/features/exploits/headers.html)）。
- そのため、手前の仕組みが付けるヘッダーで、暗号化した通信だったかを判断させる設定を、明示する。Spring Boot の設定は `server.request.header.forwarded.strategy`（値は `web-server`、`framework`、`none`）で、`web-server` を指定する。[Spring Boot の手引き](https://docs.spring.io/spring-boot/how-to/webserver.html)の「Running Behind a Front-end Proxy Server」には、"If your application runs in a supported Cloud Platform, the `server.request.header.forwarded.strategy` property defaults to `web-server`. In all other instances, it defaults to `none`." とある。どの基盤が当たるかは書かれていないので、明示する。設定の名前は、使う版（4.2.1）の部品に含まれる設定の一覧で確かめた。
- Cloud Run がそのヘッダー（`X-Forwarded-Proto`）を付けることは、読んだ Cloud Run の資料には書かれていない。HSTS と Secure が実際に付いているかは、Cloud Run に載せたあと、公開の前に、応答のヘッダーで確かめる（[テスト計画書](../05-test-plan/test-plan.md)の「公開の前の確認」）。
- Spring Security が既定で付ける守りのヘッダー（Cache-Control、Pragma、Expires、X-Content-Type-Options: nosniff、Strict-Transport-Security、X-Frame-Options: DENY、X-XSS-Protection: 0）は、外さない。

### 読み込んでよいものの指定（Content-Security-Policy）

- Content-Security-Policy（画面が読み込んでよいスクリプトなどを、ブラウザーに指定するヘッダー）を足し、自分のサイトのものに絞る。
- Spring Security が既定で付けるヘッダーの一覧（[守りのヘッダー](https://docs.spring.io/spring-security/reference/servlet/exploits/headers.html)）には入っていないので、指定して足す。
- 値は `default-src 'self'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'` とする。

### 偽の送信と、ほかのサイトからの読み取り

- 偽の送信は、[決定の記録 0001](../adr/0001-csrf.md) のとおり、合言葉（CSRF トークン）と SameSite（Lax）で防ぐ。
- どの API も、ほかのサイトからの読み取り（CORS）を許可しない。許可の指定を書かない。
- 画面のプログラムは、利用する人が入力した文字を、画面の部品としてではなく、文字として表示する。

### 予期しないエラー

- 予期しないエラーは、内部の情報を出さず、問い合わせ番号だけを返す。
- 中身は、同じ番号を付けて記録（ログ）に残す。開発する人と運用する人が、何が起きたかを追えるように、エラーの種類と、起きた場所（呼び出しの経路）を残す。
- 記録には、パスワード、合言葉、ログインの状態の番号、API の鍵、メールアドレスを書かない。データベースやメール送信のサービスが返すエラーの文には、値が含まれることがあるので、そのまま書かない（状態コードと種類を書き、文を残すときはメールアドレスなどを伏せる）。
- 記録は、標準出力に出す。Cloud Run は、標準出力と標準エラーに書いた記録を Cloud Logging に送る（[Cloud Run の記録](https://docs.cloud.google.com/run/docs/logging) "Cloud Run sends workload logs to Cloud Logging."）。

### 操作の記録

次の操作を、アプリの記録に残す。

| 分け方 | 記録する操作 |
|---|---|
| 正しく受け付けた操作 | ログインの成功、ログアウト、申請、承認、却下、知らせを送った結果（送れた、送れない） |
| 失敗や拒んだ操作 | ログインの失敗、しばらくログインできなくしたこと、偽の送信とみなして拒んだ操作、ログインしていない人の拒んだ操作（E-2）、権限がなく拒んだ操作（E-3、E-4、E-6、挙げていない URL） |

- 残す項目は、日時、だれが、何をしたか、どの申請か（申請に関わるとき）である。
- 「だれが」は、利用する人の番号で書く。ログインの失敗で、そのログインの名前の人がいるときも番号で書き、いないときは何も書かない。打ち込まれたログインの名前は書かない（パスワードを名前の欄に打ち間違えると、パスワードが記録に残るため）。
- ログインしていない人の操作と、ジョブが送った結果は、利用する人の番号がないので、そのことが分かるように書く。
- パスワード、合言葉、ログインの状態の番号、API の鍵、メールアドレスは書かない。申請の内容も書かない。
- 知らせを送れなかったときは、毎回、記録する。回数の上限に達して「送れない」にしたことも、記録する。

### 扱った承認者と日時

申請の表の列（applications.handled_by、handled_at）に持つ。画面には、表示の名前を出す。

### 受け入れること

- ログインの前の状態を、大量に作られることがある。今回は受け入れる。理由は、中身が合言葉だけで、操作しなければ消えるためである。
- 知らせが2通届くことがある（[決定の記録 0003](../adr/0003-notification-retry.md)）。
- ほかの人がわざと失敗を重ねて、ログインできなくする嫌がらせ（上の「失敗の回数とログインできない期限」）。
- パスワードの差し替えと、利用する人を止める手段は、試運転では扱わない。起動のときの登録は、すでにいる人を書き換えない。そのため、パスワードが漏れたときや、人を外すときは、データベースを直接直すしかない。
- ログインしてからの最長の時間は置かない。操作を続けている間は、ログインの状態が続く。
- 送れない知らせや、ログインの失敗の急な増え方に気づくための警告の仕組みは置かない。気づくには、記録を見る。
- ログインの状態を、Java の直列化の形で保存する（上の「ログインの状態の保存の形」）。本番では JSON にする。
