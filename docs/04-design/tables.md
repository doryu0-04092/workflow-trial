# テーブル定義書: 経費の申請と承認

言葉の意味は、[用語集](../glossary.md)にまとめる。
表どうしのつながりの図は、[ER図](er-diagram.md)にまとめる。データベースは PostgreSQL である。

## 決まり

- データベースに置くのは、データの整合を守る制約（必須、重なりの禁止、ほかの表との結び付き、値の範囲）だけとする。業務ルールは、アプリのサービス層で守る。トリガー、ストアドプロシージャ、データベースの関数は作らない。
- 表を作る道具は Flyway とする（あとの機能で表を足していけるため）。表を作る SQL は、`src/main/resources/db/migration/` に置く。

## 表の変え方

公開しているアプリを新しい版に載せ直したあとで、前の版に戻せるように（[システム構成図](architecture.md)の「載せ直し」）、表の変え方は次のとおりにする。

- 1回の変更では、足すことだけをする（空を許す列、新しい表）。
- 列や表を消す、名前を変える、必須にする変更は、前の版に戻す必要がなくなってから、別の変更で行う。
- 表を作り直すときも、新しい表を足す変更と、古い表を消す変更に分ける。
- 適用したマイグレーションのファイル（表を作る SQL のファイル）は、書き換えない。直すときは、新しいファイルを足す。

戻すときと、失敗したときの、表を作る道具の働きは、次のとおりである。

- 前の版のアプリは、データベースに自分の知らない新しいマイグレーションが適用されていても、起動できる。[ignoreMigrationPatterns の説明](https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-ignore-migration-patterns-setting)の初めの値は `*:future` で、"By default, `future` migrations are ignored." とある。このアプリは、この設定を変えない。
- マイグレーションは、1ファイルを1つのトランザクションで適用する。途中で失敗すると、そのファイルの変更は残らない。[Flyway のトランザクションの扱い](https://documentation.red-gate.com/flyway/flyway-concepts/migrations/migration-transaction-handling)に "Flyway wraps the execution of each migration script in a single transaction and applies them in order." とある。

## 表の一覧

| 表 | 中身 | 形を決めるもの |
|---|---|---|
| users | 利用する人 | このシステム |
| applications | 申請 | このシステム |
| notifications | 知らせ | このシステム |
| SPRING_SESSION | ログインの状態 | 部品（Spring Session JDBC） |
| SPRING_SESSION_ATTRIBUTES | ログインの状態の中身（CSRF トークンを含む。CSRF トークンは、CSRF、つまりほかのサイトがログインしている人のふりをして操作を送らせることを防ぐための、推測できない値） | 部品（Spring Session JDBC） |

## users（利用する人）

| 列 | 意味 | 値の種類 | 制約 |
|---|---|---|---|
| id | 利用する人の番号 | bigint | 主キー。自動で振る |
| login_name | ログインの名前 | varchar(100) | 必須。重なりを禁止。空欄を許さない |
| display_name | 表示の名前 | text | 必須。空欄を許さない |
| email | 利用する人のメールアドレス（知らせの送信には使わない） | text | 必須。空欄を許さない。重なりは許す |
| password_hash | パスワードのハッシュ。そのままのパスワードは持たない | text | 必須。空欄を許さない |
| is_applicant | 申請者の役割を持つか | boolean | 必須 |
| is_approver | 承認者の役割を持つか | boolean | 必須。is_applicant と is_approver の少なくとも一方は真 |
| failed_login_count | 続けてログインに失敗した回数 | integer | 必須。初めは0。0以上 |
| locked_until | ログインできない期限。期限がないときは空 | timestamptz | 空を許す |

- **役割の持ち方:** 1人が両方の役割を持てる（BR-4）ので、役割ごとの列を2つ持つ。役割の別の表にはしない。理由は、役割は2つだけと決まっていて、役割を足したり変えたりする画面がなく、列の方が読み取りと制約が簡単になるためである。役割を増やすときは、表を作り直す（上の「表の変え方」のとおり、新しい表を足す変更と、古い表や列を消す変更に分ける）。
- ログインの名前と表示の名前は、別の列にする。名前として出すのは、display_name だけである（知らせには、番号も出す）。
- login_name の100文字は、SPRING_SESSION の PRINCIPAL_NAME（ログインしている人の名前が入る）の長さに合わせる。
- email は、知らせの送信に使わない（知らせは、決めた宛先に送る。[決定の記録 0002](../adr/0002-mail-service.md)）。列を残すのは、自分のドメインを登録したときに、利用する人のメールアドレスあてに戻せるようにするためである。
- email の重なりを許すのは、知らせの送信にも、人を見分けることにも使わないためである。

## applications（申請）

| 列 | 意味 | 値の種類 | 制約 |
|---|---|---|---|
| id | 申請の番号 | bigint | 主キー。自動で振る |
| applicant_id | 申請者 | bigint | 必須。users.id との結び付き |
| amount | 金額（円） | integer | 必須。1以上 1,000,000 以下 |
| content | 内容 | varchar(200) | 必須。200文字まで。空欄（空白だけを含む）を許さない |
| status | 申請の状態 | text | 必須。PENDING（申請中）、APPROVED（承認済み）、REJECTED（却下）のどれか |
| handled_by | 扱った承認者 | bigint | users.id との結び付き。申請中のときは空、ほかの状態のときは必須 |
| handled_at | 扱った日時 | timestamptz | 申請中のときは空、ほかの状態のときは必須 |
| applied_at | 申請した日時 | timestamptz | 空を許す。初めの値は付けない。申請するときは、アプリが必ず入れる |

- 金額の上限（1,000,000円）と内容の長さの上限（200文字）は、根拠なし（試運転の値）。
- 内容の長さは、データベースの数え方（コードポイントの数）で数える。アプリの入力の確かめも、同じ数え方にする。
- 空白には、全角の空白も含める。制約の式は `REGEXP_LIKE(content, U&'[^…]')`（空白でない文字が1つ以上ある）で、`…` には、アプリの確かめと同じ範囲（Java の `Character.isWhitespace` か `Character.isSpaceChar` に当たる28文字。U+0009〜U+000D、U+001C〜U+0020、U+00A0、U+1680、U+2000〜U+200A、U+2028、U+2029、U+202F、U+205F、U+3000）を1文字ずつ並べる。同じ結果になることはテストする。
- 自分の申請を扱えないこと（BR-3）は業務ルールなので、制約にせず、サービスで守る。
- applied_at を必須にしないのは、前からある行に正しい日時がないことと、前の版のアプリがこの列を指定せずに行を入れること（必須にすると、前の版に戻したときに申請が失敗する）による。空のままの行は、画面で「記録なし」と出す。

## notifications（知らせ）

| 列 | 意味 | 値の種類 | 制約 |
|---|---|---|---|
| application_id | どの申請の知らせか | bigint | 主キー。applications.id との結び付き |
| status | 知らせの状態 | text | 必須。UNSENT（未送信）、SENT（送信済み）、FAILED（送れない）のどれか |
| send_count | 送った回数（送れなかった回も数える） | integer | 必須。初めは0。0以上 |
| next_send_at | 次に送る時刻 | timestamptz | 未送信のときは必須、ほかの状態のときは空 |

- 1件の申請の承認か却下は1回だけなので、知らせは申請ごとに1件までである。そのため、申請の番号を主キーにする。
- 「送っている途中」を示す印の列は持たない。送れたことを確かめてから、送信済みにする（[決定の記録 0003](../adr/0003-notification-retry.md)）。
- 知らせの本文は持たない。送るときに、applications と users から作る。
- 「古いもの」の順は、申請の扱った日時（applications.handled_at）が早い順とする。

## SPRING_SESSION（ログインの状態）

表の形は、部品（Spring Session JDBC）が決めたものをそのまま使う。部品の版 4.2.0 に入っている `schema-postgresql.sql` で確かめた。使う版を固定するときに、もう一度確かめる。列の時刻は、部品が数値で持つ。

| 列 | 意味 | 値の種類 | 制約 |
|---|---|---|---|
| PRIMARY_ID | 表の中でログインの状態を決める番号 | char(36) | 主キー |
| SESSION_ID | ログインの状態の番号（Cookie でやり取りする） | char(36) | 必須。重なりを禁止 |
| CREATION_TIME | 作った時刻 | bigint | 必須 |
| LAST_ACCESS_TIME | 最後に使った時刻 | bigint | 必須 |
| MAX_INACTIVE_INTERVAL | 操作しなくても残る長さ（秒） | integer | 必須 |
| EXPIRY_TIME | 期限が切れる時刻 | bigint | 必須 |
| PRINCIPAL_NAME | ログインしている人の名前。ログインの前は空 | varchar(100) | 空を許す |

## SPRING_SESSION_ATTRIBUTES（ログインの状態の中身）

| 列 | 意味 | 値の種類 | 制約 |
|---|---|---|---|
| SESSION_PRIMARY_ID | どのログインの状態の中身か | char(36) | 必須。主キーの一部。SPRING_SESSION.PRIMARY_ID との結び付き（元の行を消すと、一緒に消える） |
| ATTRIBUTE_NAME | 中身の名前 | varchar(200) | 必須。主キーの一部 |
| ATTRIBUTE_BYTES | 中身。CSRF トークンと、ログインしている人の情報が入る | bytea | 必須 |

- ログインの状態の中身に、パスワードとパスワードのハッシュは入れない。
- ATTRIBUTE_BYTES は、ログインした人の情報と CSRF トークンの、2種類の決まった形の JSON の文字（UTF-8）である（[処理の設計書](processing.md)の「ログインの状態の保存の形」）。
