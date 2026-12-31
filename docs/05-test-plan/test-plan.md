# テスト計画書: 経費の申請と承認

言葉の意味は、[用語集](../glossary.md)にまとめる。
この資料は、仕様と設計の資料で決めたことを、何で、どこまで確かめるかを決める。テストで使うデータベースを決めた理由は、[決定の記録 0005](../adr/0005-test-database.md)に書く。

## テストの段

テストは、次の6つの段に分ける。

| 段 | 中身 | 動かすところ |
|---|---|---|
| T-1 | 単体のテスト（部品を1つずつ確かめる。画面のプログラムを含む） | 手元と CI（GitHub の上で自動でテストを動かす仕組み） |
| T-1b | 結合のテスト（部品をつないで確かめる） | 手元と CI。本物の PostgreSQL を使うものは、CI（流す時は下の「CI で流す時」）。手元は、公開の前の確認では必ず流し、ほかは動かしたいときだけ |
| T-2 | 層の決まりのテスト | 手元と CI |
| T-3 | E2E テスト（端から端まで通すテスト。画面は除く） | CI（流す時は下の「CI で流す時」）。手元は、公開の前の確認では必ず流し、ほかは動かしたいときだけ |
| T-4 | 画面の自動テスト（ブラウザーを動かして画面を通す） | 手元。公開の前の確認では必ず流し、画面が変わる載せ直しの前にも必ず流す。ほかは動かしたいときだけ。CI では流さない |
| T-5 | 公開の前の確認と、載せ直しの確認 | Cloud Run（Google のアプリを動かすサービス）の上。公開の前の画面の自動テスト（T-4）と E2E テスト（T-3）、載せ直しの前の確かめは手元 |

### CI で流す時

CI で流す名前が IT で終わるテストは、本物の PostgreSQL を使う結合のテストと E2E テスト（画面を除く、バックエンドからデータベースまで）である。時間がかかるので、それに影響しうる変更のときに流す。画面の自動テスト（T-4。名前が `ScreenIT` で終わる）は、CI ではどの時も流さない。

| CI が動く時 | 本物の PostgreSQL を使う結合のテストと E2E テスト |
|---|---|
| main に向けたプルリクエストで、変わったファイルがすべて下の「影響しない場所」にあるとき（上げたときも、更新したときも、開き直したときも） | 流さない |
| main に向けたプルリクエストで、ほかの場所のファイルが1つでも変わっているとき（同上） | 流す |
| main 以外のブランチに向けたプルリクエスト（同上） | 中身によらず流す |
| main に入ったあと | 流さない |

- 単体のテスト（画面のプログラムのものを含む）、H2 を使う結合のテスト、層の決まりのテスト、通らない分岐を記録に出すこと（K-3）、コンテナのイメージの組み立て（W-5）は、どの時も流す。
- 影響しない場所は、次のものだけである。どれにも当たらないファイルは、影響するものとして扱う。

| 影響しない場所 | 中身 |
|---|---|
| `docs/` の下、`.claude/` の下、いちばん上のフォルダの `*.md`、`.github/` の下の `*.md` | 文書など |
| `src/test/unit/` の下 | 単体のテスト（画面のプログラムのものを含む。どの時も流す） |
| `src/main/resources/static/` の下 | 画面のファイル（書き方、プログラムの動き、配り方は、どの時も流す単体のテストと結合のテストで確かめる） |
| `src/test/e2e/java/com/example/expense/screen/` の下 | 画面の自動テスト（CI では流さない） |
| いちばん上のフォルダの `Dockerfile`、`.dockerignore`、`.gitignore` | コンテナのイメージの作り方（組み立ては、どの時も確かめる）と、対象から外すファイルの指定 |

- 見分けは、プルリクエストの全体の差分（main との違い）で行い、最後のプッシュだけでは見ない。見分けられないときは流す。差分を取れなければ、CI を失敗にする。
- main 以外のブランチに向けたプルリクエストで中身によらず流すのは、差分が向き先との違いになるためである。流さずに付いた成功が、向き先を main に変えたあとに残らないようにする。
- main に入ったあとに流さないのは、main に入れる前に最新の main に合わせることが必須で、入る中身がプルリクエストで確かめたものと同じになるためである。

### 段と置き場所

テストのコードは `src/test/` の下に置く。Java のテストは、置き場所（ソースの根）を4つに分ける。画面のプログラム（JavaScript）の単体のテストは、Java とは別の置き場所に置く。下の表の `…` は、パッケージ `com/example/expense` である。

| 置き場所 | 段 | 下の分け方 |
|---|---|---|
| `src/test/unit/java/…` | T-1 と T-2 | `controller`、`service`、`dto`、`domain`、`security`、`web`、`password`、`log`、`startup`、`mail`（本番と同じパッケージ）、`architecture`（T-2）、`screen` |
| `src/test/integration/java/…` | T-1b | `auth`、`application`、`notification`、`startup`、`screen`、`repository`、`database` |
| `src/test/e2e/java/…` | `api` は T-3、`screen` は T-4 | `api`（サーバーの入口から通す）、`screen`（ブラウザーの画面から通す） |
| `src/test/support/java/…` | テストで共通に使う部品（テストは置かない） | `support` |
| `src/test/unit/js/` | T-1（画面のプログラム） | 画面ごとのテストと、画面に共通の動きのテスト（名前の終わりが `.test.js`）。`support` は、テストで共通に使う部品 |

- テストの設定のファイル（`src/test/resources/`）は、どの段でも同じ場所に置く。
- Java の単体のテストのうち、本番の部品を確かめるものは、パッケージを本番と同じにする。ほかのパッケージから呼べない（`public` でない）ものを、本番のコードを変えずに呼べるようにするためである。
- 単体と結合の線引き: 業務の処理を持つ本物のサービスやデータベースをつなぐもの、アプリ全体を起こすものは、結合のテストとする。設定1つだけを組み立てて確かめるものは、単体のテストとする。記録や応答を書くだけの部品を本物で使うものも、単体のテストとする。画面のプログラムを、サーバーにつながず、応答を偽物にして確かめるものは、単体のテストとする。

### T-1: 単体のテスト

- 仕様と設計で決めた動きと、情報やデータを守る動き（合格の基準の K-4 の「確かめる動き」）を、いちばん見つけやすい段で確かめ、同じ確かめを重ねない。単体のテストは、そのうち単体の段でいちばん見つけやすいものに入れる。CI で流すほかの段のテストが同じ動きを確かめていれば、必須にしない。画面のプログラムの処理を足すか変えたときは、その単体のテストを必ず入れる。
- 確かめる対象になる部品（クラス）は、コントローラー（要求の受け口）、サービス（業務ルールを受け持つ部品）、メール送信の部品、設定のうち処理を持つもの、起動のときの利用する人の登録、知らせ直しのジョブの入口などである。メソッドは、処理のまとまりである。ジョブは、Cloud Run のジョブで、画面の要求を受けるサービスとは別に、決まった時刻に起こされ、処理をして終わるプログラムである。
- データを入れるだけのクラス（データベースの表の形、API の入力と応答の形）には入れない（合格の基準の K-4）。
- リポジトリ（データの読み書きの部品）は、インターフェース（呼び方だけを決めて、中身を持たないもの）だけを書く部品で、データベースがなければ確かめられないので、それ自体には入れない。本物の動きは、本物の PostgreSQL を使う結合のテスト（T-1b）で確かめる。
- 手元のメモリの上だけで動かし、外のデータベースも Docker（アプリやデータベースを手元で立てる道具）も使わない。
- サービスのテストは、リポジトリのインターフェースに、メモリの上の偽物をつなぐ。
- データベースが要る単体のテストは、メモリの上で動くデータベース H2 を、PostgreSQL に似せる設定で使う。アプリ全体を起こすテストは、単体のテストではなく、結合のテスト（T-1b）に置く。
- メール送信は、メール送信の偽の部品（本物のメールを送らない、テスト用の部品）を使う。

#### 画面のプログラムの単体のテスト

画面のプログラム（`src/main/resources/static/js/`）は、Node.js（画面のプログラムをブラウザーの外で動かすもの）に初めから入っているテストの道具（`node:test`）と、jsdom（画面の部品の動きをまねる道具）で確かめる。本番の HTML とプログラムをそのまま読み込み、API の応答と画面の移動だけを偽物にする。サーバーもデータベースも使わない。

期待の値は、仕様と設計の資料を基準にする。資料に文言や形が書かれていない表示（読み込みの失敗や送信できなかったときの文、ログインの失敗の文、欄ごとの文、操作の結果の文、申請が0件のときの文、確かめの表示の見出し、画面の金額と日時の形）は、今の画面のプログラムと画面の自動テストを基準にする。

| もの | 版 | 取得元 |
|---|---|---|
| Node.js | 24.24.0（LTS の 24 系。CI で固定する） | [nodejs.org](https://nodejs.org/)。CI では `actions/setup-node` が用意する |
| jsdom | 31.3.0（`src/test/unit/js/package.json` で固定し、一緒に入る部品は `package-lock.json` で固定する） | [npm の登録所](https://registry.npmjs.org/) |

- 手元では、初めの1回だけ、部品を入れる準備として `npm --prefix src/test/unit/js ci --ignore-scripts` を実行する。そのあとは、`npm --prefix src/test/unit/js test` の1つのコマンドで流せる。CI も同じコマンドを使う。`./mvnw verify` には組み込まない。
- テストのファイルが1つもないときと、中でテストが1件も流れないファイルがあるときは、失敗にする。
- 通った分岐の割合は、流した記録に出す。合否には使わない（K-3）。
- 壊す役（壊れる前提でテストを書く AI の役）を動かす前には、手元の `src/test/unit/js/node_modules/` を消す（`src/test/` の下に、Git の記録に入っていないファイルを残さないため）。消したあとは、上の準備のコマンドで入れ直す。

### T-1b: 結合のテスト

- 密接に関係する部品の間の、データの流れと、受け渡すデータの中身を確かめる。
- 結合のテストには、H2（メモリの上で動くデータベース）を使うものと、本物の PostgreSQL を使うものがある。
  - **H2 を使うもの:** 単体のテストと同じく、手元のメモリの上だけで動かし、外のデータベースも Docker も使わない。データベースが要る場合は、単体のテストの延長として、単体のテストと同じ H2 を、PostgreSQL に似せる設定で使う。
  - **本物の PostgreSQL を使うもの:** リポジトリの読み書きと、表の作り（制約と、表を変えたときに前からあるデータが変わらないこと）を確かめる。置き場所は `repository` と `database` である。データベースの本物の動きは、ここと E2E テスト（T-3）で確かめる。
- つなぐ部品は本物を使い、つながない外の部品（リポジトリ、メール送信）は偽物に差し替える。例: 受け口（コントローラー）と業務の処理（サービス）をつないで、入力から応答までのデータを確かめる。
- ファイルの名前は、H2 を使うものは終わりを `IntegrationTest` にする。単体のテストと同じ仕組み（surefire。組み立ての道具 Maven の、単体のテストを動かす部品）で動き、分岐を数える記録（合格の基準の K-3）にそのまま入る。本物の PostgreSQL を使うものは、終わりを `IT` にする。E2E テストと同じ仕組み（failsafe。Maven の、データベースなどを使うテストを動かす部品）で動き、分岐を数える記録には入らない。E2E テストのファイルの名前も、終わりを `IT` にする。画面の自動テスト（T-4）は、E2E の `screen` の置き場所の下の、終わりが `ScreenIT` の名前にし、E2E テスト（T-3）と見分ける。failsafe は、ふだんは名前の終わりが `ScreenIT` のものを動かさず、`-Pscreen` を付けたときに、名前の終わりが `IT` のものをすべて動かす。
- 実行の結果は、テストのクラスごとに、クラスの名前つきで記録に残る。名前の終わりの `IntegrationTest` と、パッケージの `repository`、`database` で、結合のテストとして実行されたことが分かる。K-3 の記録は、通った分岐を合わせて数えるためのもので、どのテストを実行したかの記録ではない。

### T-2: 層の決まりのテスト

- 呼ぶ向き（コントローラー → サービス → リポジトリ）が守られていることを、ArchUnit（部品どうしの呼び方の決まりを確かめるテストの道具）で確かめる。
- 置き場所（パッケージ）どうしは、[処理の設計書](../04-design/processing.md)の「プログラムの分け方」の表にある向きだけで呼び、呼び出しが輪にならないことを確かめる。
- ジョブの入口と、起動のときの利用する人の登録の呼び出しは、コントローラーと同じ位置づけとし、サービスだけを呼ぶことを確かめる。

### T-3: E2E テスト

- バックエンド（サーバー側のプログラム）の API からデータベースまでを、業務の流れの順に通して確かめる。
- 目的は、画面だけを除いた、本物のサーバー側の動きを正確に確かめることである。データベースへの読み書きができることと流れに加えて、実際のデータを流し入れ、想定どおりの結果がデータベースに書き込まれていることを確かめる。
- リポジトリと表の作りだけを確かめるテストは、全体を通さないので、E2E テストではなく、本物の PostgreSQL を使う結合のテスト（T-1b）とする。
- すべての処理を E2E テストで確かめることはしない。トランザクションなどで守る重要な処理と、このシステムを作る主な部品に関わるところに絞る。下の対応表で段に T-3 がある項目のうち、どれに絞るかは、機能ごとに決める。ログインの機能の分は、下の「ログインの機能の E2E テストの絞り込み」のとおりである。ほかの機能の分は、対応表のとおりに確かめる。
- テストが通った範囲の率（割合）は気にせず、主な処理が確かめられているかを見る。通らない分岐の記録（合格の基準の K-3）は、単体のテストと、H2 を使う結合のテスト（T-1b）の分を数え、E2E テストの記録は数えない。

#### ログインの機能の E2E テストの絞り込み

- 本物の PostgreSQL を使う結合のテスト（T-1b）で確かめる: 利用する人の表とログインの状態の表の作り、利用する人のリポジトリ。
- E2E テストで確かめる: ログインから自分の確認とログアウトまでの流れ、ログインの状態の作り直しと30分の指定、CSRF トークン（CSRF、つまりほかのサイトがログインしている人のふりをして操作を送らせることを防ぐために、システムが作る推測できない値）のない送信の拒否、続けて失敗してログインできなくなること（同時の送信を含む）、失敗の応答が同じであること、起動のときの登録（書き換えないこと、同時の登録、途中の失敗で全部取り消すこと）、挙げていない入口と `/error`、本物のサーバーでのエラーの返り方。
- 単体と結合のテストで確かめ、E2E テストには入れない: E-7、G-3、G-6、G-8。
- 上の2つに挙げていない項目で、この機能に当たる段が T-3 の行は、対応表のとおり E2E テストでも確かめる。
- 時間の境目（14分59秒と15分、29分59秒と30分）は、W-1 のとおり、単体と結合のテストで確かめる。

#### データベースを使うテストの分け方（T-1b と T-3）

失敗したときに、原因が、データベースの表の作り、リポジトリ、バックエンドのほかの部品のどれにあるかを切り分けられるように、本物の PostgreSQL を使うテストを次の3つに分ける。表の作りとリポジトリは結合のテスト（T-1b）、通しは E2E テスト（T-3）である。データベースの中身の確かめは、リポジトリを通さず、直接読み出して行う。3つは、それぞれ自分で使うデータを用意し、ほかのテストが残したデータに頼らない。

| 分け方 | 通すもの | 確かめること |
|---|---|---|
| 表の作り | データベースに直接、データを書き込む。アプリの部品は通さない | 制約（必須、重なりの禁止、ほかの表との結び付き、値の範囲）。合わない値は拒まれる。合う値が入ることは、リポジトリのテストと E2E テストで確かめる |
| リポジトリ | リポジトリと本物のデータベース | 入れた・書き換えたデータが、想定どおりに書き込まれる。読み出した内容が、入っているデータと合う |
| 通し | API からデータベースまで | 要求への応答と、データベースに書き込まれた結果 |

| 失敗のしかた | 原因を探すところ |
|---|---|
| 表の作りが失敗する | データベースの表の作り |
| 表の作りは通り、リポジトリが失敗する | リポジトリ |
| 表の作りとリポジトリは通り、通しが失敗する | バックエンドのほかの部品（コントローラー、サービス、設定など） |

#### 入れるデータと、確かめる結果

- 業務の要件に合うデータと、合わないデータの両方を入れる。
- 合わないデータや、してはいけない操作では、次を確かめる。
  - API は、仕様で決めた 400 番台の番号を返す（[API の仕様](../03-specification/api.md)のエラー）。
  - データベースには書き込まれず、前の内容が変わらない。表の作りでは、制約が拒む。
  - 例外（エラー）を扱う処理が動き、仕様で決めた形で返る。
- 応答、データベースの中身、残る記録が、たがいに食い違わないことを確かめる。

#### 通しで確かめること

- 流れの例: ログイン → 申請 → 別の人が承認 → 知らせが記録される → 申請者が結果を見る。
- ほかに、次のことを確かめる。申請の更新と知らせの記録は、片方が失敗したら両方が戻ること、知らせ直し、続けて失敗してログインできなくなること、2人の承認者が同時に扱うこと、CSRF トークンのない送信を拒むこと、ログアウトでログインの状態が消えること、他人の申請は「ない」と返すこと。

#### 使うデータベースと部品

- E2E テストと、本物の PostgreSQL を使う結合のテスト（T-1b）のデータベースは、本物の PostgreSQL 18 を使う。CI では、GitHub のサービスのコンテナ（テストの間だけデータベースを立てる機能）で立てる。手元では、公開の前の確認で流すときと、動かしたいときに、Docker Desktop で PostgreSQL を立てる。
- CI のサービスのコンテナに渡す PostgreSQL のパスワードは、その場限りの試験の値とし、本物の秘密と同じ値にしない。
- メール送信は、メール送信の偽の部品を使う。

### T-4: 画面の自動テスト

画面の自動テスト。Playwright for Java（Chromium）で、アプリを起こし、本物の PostgreSQL（`e2e` のプロファイル）を使う。CI では流さない。公開の前の確認で画面の状態を確かめるときに、手元で `./mvnw verify -Pscreen` を実行し、E2E テストと一緒に流す（「公開の前の確認」の 5）。画面が変わる載せ直しの前にも、同じコマンドで流す（「載せ直しの確認」の「手元で行うこと」）。ほかは、手元で動かしたいときだけである。

ふだんの画面の側は、次のテストで確かめる。

- 単体のテスト: 画面のファイルの書き方と、画面のプログラム（JavaScript）の動き。
- 結合のテスト（H2）: 画面のファイルの配り方と、画面が呼ぶ API の応答。

これらは、本物のブラウザーを動かさず、画面のプログラムをサーバーにつながないので、見た目、本物のブラウザーでの画面の移り方と「戻る」、Cookie、ブラウザーの CSP（Content-Security-Policy。画面が読み込んでよいものをブラウザーに指定するヘッダー）の指定の効き方、サーバーとのつながりは確かめない。これらは、画面の自動テスト（T-4）と、責任者が画面で触る確かめ（T-5）で確かめる。

- ファイルは、テストの E2E の `screen` の置き場所（`src/test/e2e/java/` の下）に置き、名前の終わりを `ScreenIT` にする。
- メール送信は、メール送信の偽の部品を使う。テストは、自分で使うデータを用意する。
- 画面の操作だけでは起こせないエラーの表示は、ブラウザーの側で要求や応答を差し替えて確かめる。

#### ブラウザーと動かす部品の取得元と版

ブラウザーは、手元で、下の Playwright の版に結び付いた Playwright 自身の手順（`com.microsoft.playwright.CLI` の `install --only-shell chromium`）で、初めに取っておき、テストの実行中には取りに行かない。

| もの | 版 | 取得元 |
|---|---|---|
| Playwright for Java（`com.microsoft.playwright` の `playwright`、`driver`、`driver-bundle`） | 1.66.1（`pom.xml` で固定） | Maven Central |
| Node.js（`driver-bundle` に含まれ、部品を動かすもの） | v26.15.1（Windows 版で確かめた） | Maven Central（`driver-bundle` の中） |
| Chrome Headless Shell（Chromium の画面を出さない版） | 161.0.8219.4（Playwright の番号 1260） | `https://cdn.playwright.dev/builds/cft/161.0.8219.4/` |
| FFmpeg（一緒に取られる） | Playwright の番号 1013 | `https://cdn.playwright.dev/dbazure/download/playwright/builds/ffmpeg/1013/`（予備は `playwright.download.prss.microsoft.com`） |
| winldd（Windows だけで使う） | Playwright の番号 1007 | `https://cdn.playwright.dev/dbazure/download/playwright/builds/winldd/1007/` |

CI では画面の自動テストを流さないので、ブラウザーを取らない。手元で取るときも、OS の部品の追加の取得（`--with-deps`）はしない。

### T-5: 公開の前の確認と、載せ直しの確認

T-5 は、次の2つである。

- **公開の前の確認:** Cloud Run に載せないと確かめられないことと、責任者が画面で触って確かめることを、公開の前に確かめる。画面の自動テスト（T-4）も、この確認の中で、手元で流す。進め方は、下の「公開の前の確認（T-5）」にまとめる。
- **載せ直しの確認:** 公開しているアプリを新しい版に載せ直すときに確かめる。載せ直す前に手元で行うことと、Cloud Run の上で行うことがある。進め方は、下の「載せ直しの確認（T-5）」にまとめる。

## テストのやり方

### W-1: 時間で動きが変わるもの

時間（10分、15分、30分など）は、テストの中で時計を進められる作りにして確かめる。本当には待たない。時間で動きが変わるものは、境目の前後で確かめるテスト（境界値のテスト）にする。単体のテストと、結合のテスト（T-1b）で行う。

| 確かめること | 境目の前後 |
|---|---|
| 続けて失敗してログインできない15分 | 14分59秒ではログインできず、15分00秒でできる |
| しばらく操作しないときの30分 | 29分59秒ではログインの状態が使え、30分00秒で使えなくなる |
| 知らせ直し | 前の状態を残したまま、時計だけを10分ずつ進める（10分の区切り）。1回目から7回目まで毎回正しく動き、7回目のあとに「送れない」になる |

- 本当の時間での確かめは、完成の前に1回行う（知らせ直しは、下の公開の前の確認の 2 で、Cloud Run の上で送り直しを1回見る。合計7回のあとに「送れない」になることは、時計を進めるテストで確かめる）。
- 時計を進める作りが、部品（Spring Session）が持つ30分の期限にも効くかは、実装のときに確かめる。

### W-2: ログインの照合にかかる時間

ログインの照合にかかる時間を揃える作り（対応表の G-1）は、自動のテストでは、次のことを確かめる。ログインの名前がない、パスワードが違う、しばらくログインできない状態の、どれでも、照合が1回行われ、同じ応答が返る。

時間を比べることは、結果がぶれやすいので、自動のテストに入れない。かかる時間は、実装のときに手元で1回計り、目立つ差がないかを見て、結果をプルリクエストに残す。

### W-3: 同時の数

同時の数（照合は同時に4件まで、2人の承認者が同時に扱う、5回の失敗でログインできなくなる）は、テストの中で同時に要求を出して確かめる。大量の要求を送る負荷のテストは行わない。

### W-4: 本物のメール

本物のメールは、テストで送らない。本物のメールを送るのは、下の公開の前の確認と、公開のあとに、決めた宛先（試験用のアドレス）へ送るときだけである。

### W-5: コンテナのイメージの組み立て

CI の必須のチェックのジョブの最後で、コンテナのイメージが組み立てられることを確かめる。組み立てるだけで、イメージはどこにも送らない。組み立てたイメージを動かすことは、CI ではしない。作り方の決まりは、[システム構成図](../04-design/architecture.md)の「コンテナのイメージ」にある。

### 実装のときに確かめること

- 単体のテストと、H2 を使う結合のテストで使う H2 で、ログインの状態の表の列の型（バイトの並びを入れる bytea）や、空白だけの内容を拒む制約が、そのまま動くか。
- 時計を進める作りが、Spring Session の30分の期限にも効くか（W-1）。

## 合格の基準

### K-1: すべてのテストが通る

CI で流すテストが、すべて通る。名前が IT で終わるテストを CI で流す時は、「テストの段」の「CI で流す時」による。画面の自動テスト（T-4）は CI では流さないので、公開の前の確認と、画面が変わる載せ直しの前に手元で流し、すべて通る。

### K-2: 仕様で決めた動きがすべて通る

仕様で決めた動きが、すべてテストで通っている（下の対応表の全項目にテストがある）。T-4 と T-5 の項目は、公開の前の確認で満たす。公開のあとの変更で足した項目と、載せ直しの項目は、載せ直しの確認で満たす。失敗したときの項目は、失敗が起きたときだけ見て、わざとは起こさない。

### K-3: 一度も通らない分岐は、記録に出す

- テストで一度も通らなかった分岐（`if` と `switch` で分かれる道。例外の処理は数えない）を、JaCoCo（テストがコードのどこを通ったかを数える道具）で数える。
- 単体のテストと、H2 を使う結合のテスト（T-1b）の記録を合わせて数える。数えるのは、surefire が動かすテストの記録だけである。H2 を使う結合のテストは、単体のテストと同じ仕組み（surefire）で動くので、同じ記録に入る。本物の PostgreSQL を使う結合のテストと E2E テストは、failsafe が動かすので、数えない。
- リポジトリは、インターフェースだけの部品で、こちらで書いた分岐を持たないので、数える対象にならない。本物の動きは、本物の PostgreSQL を使う結合のテスト（T-1b）で確かめる。
- 通らなかった分岐の数と、それがあるクラスの名前（パッケージ名とクラス名と数）を、CI の記録に出す。合否には使わないので、0 でなくても CI は失敗にならない。テストが失敗したときは、CI が失敗になる。
- 記録に出た分岐は、K-4 の「確かめる動き」に当たるなら、テストを足す。当たらなければ、そのままでよい。
- テストの抜けは、作業の中で見つける。セキュリティ確認役（外に出すものに危ないところがないかを見る AI の役）が、差分から見て、検証役（作ったものが決めたとおりかを判定する AI の役）に伝える。検証役は、K-4 の「確かめる動き」に照らして、直しにするかを決める。
- 通らなかった分岐の数とクラスの名前を記録に出すのは Java だけである。画面のプログラム（JavaScript）の処理は、CI で流す単体のテスト（T-1）と、公開の前と画面が変わる載せ直しの前の画面の自動テスト（T-4）で確かめる。単体のテストが通った分岐の割合は CI の記録に出すが、合否には使わない（Node.js の数え方は、まだ試しの扱いの機能で、Java の数え方と同じでもないため）。CI が通っても、本物のブラウザーとサーバーでの画面の動きは確かめられていない。
- 割合の数（何%以上で合格）は置かない。

根拠は、次のとおりである。

- [JaCoCo の数え方の説明](https://www.jacoco.org/jacoco/trunk/doc/counters.html)に、"JaCoCo also calculates branch coverage for all `if` and `switch` statements."、"Note that exception handling is not considered as branches in the context of this counter definition." とある。同じページに、Java が自動で作るコード（synthetic）で、思わぬ結果が出ることがある旨の説明がある。
- [JaCoCo の check の説明](https://www.jacoco.org/jacoco/trunk/doc/check-mojo.html)に、`haltOnFailure`（"Halt the build if any of the checks fail."）があり、counter に `BRANCH`、value に `MISSEDCOUNT` がある。`haltOnFailure` を `false` にすると、確かめを満たさなくても組み立てを止めず、足りないことが記録に出る。通らない分岐があるときとないときの記録の出方は、手元で流して確かめた。

### K-4: テストが要るかは、段ごとの目的で判断する

単体のテスト、結合のテスト、E2E テストは、目的が違う。テストが要るかは、段ごとに、その目的に照らして判断する。ある段で要らないことを理由に、ほかの段も要らないとはしない。仕様と設計で決めた動きと、情報やデータを守る動きは、いちばん見つけやすい段で確かめ、同じ確かめを重ねない。

「確かめる動き」の基準と項目は、次のとおりである。

カバレッジの数値ではなく、仕様上の必要性と失敗時の影響度を基準とし、重要な処理のテストを重点的に実装すること。

表は一般の項目である。テストを求めるのは、このうち、仕様と設計で決めた動きと、情報やデータを守る動きに当たるものだけとする。

| 項目 | 確かめること |
|---|---|
| 要求・要件・仕様の充足 | 資料で決めた動き、業務のルール、状態の移り変わり、API（入力の決まり、エラー、確かめる順）、画面の決まりのとおりに動く |
| 認証・認可・セキュリティ | ログイン、続けて失敗したときの制限、ログアウト、期限切れ。権限のない人が見たり操作したりできない。CSRF や不正な入力を断る。応答、エラーの文、記録、知らせなど、どこからも、秘密や、見せてはいけない個人情報が出ない |
| データ整合性・永続性 | 保存した値がそのまま読める。データベースの制約で守ると決めた値や組み合わせを、データベースも断る。表の作りを変えても、今あるデータが壊れない |
| トランザクション・ロールバック | 途中で失敗したら全部が元に戻り、一部だけ残らない。確定する前に、メールなど取り消せないことをしない |
| 並行処理・競合制御 | 同時に操作しても、決まるのは1回だけ。回数や金額を数え落とさない |
| 二重処理・重複登録の防止 | 2回押す、送り直す、処理をやり直す、のどれでも二重にならない（受け入れると決めたものを除く） |
| 外部システム連携 | 外の相手の失敗、遅れ、想定外の応答でも、本体の処理が壊れない。送り先と中身を取り違えない |
| 境界値・異常系・例外処理 | 上限と下限のちょうどと1つ外、空、形の違う値。期限や時刻の境目 |
| 障害対応・復旧処理 | データベースや外部が止まったときに、安全な側で止まる。戻ったあとに続きから処理できる。設定が足りないか、利用する人の一覧のような起動に要るものが崩れているときは、設計のとおりに起動を止める |
| 回帰テスト・不具合の再発防止 | 直した不具合ごとに、同じ不具合を見つけるテストを残す（今あるテストが見つけるなら、足さない） |

守りの動き（表の「認証・認可・セキュリティ」「データ整合性・永続性」「トランザクション・ロールバック」「並行処理・競合制御」「二重処理・重複登録の防止」と、ほかの項目のうち、情報が漏れることやデータが壊れることを防ぐ動き）は、CI で流す段のどれかで必ず確かめ、CI で流さない画面の自動テストだけに頼らない。分岐を通すためだけのもの、部品そのものの動き、部品どうしの約束で来ない値を確かめるテストは、書かない。

| テスト | 目的 | 要るかを判断するとき |
|---|---|---|
| 単体のテスト（T-1） | 業務の要件と仕様に合った処理になっていることを確かめる | 確かめる動きを持つ処理のうち、単体の段でいちばん見つけやすいものができたとき。CI で流すほかの段のテストが同じ動きを確かめていれば、必須にしない。画面のプログラムの処理を足すか変えたときは、その単体のテストを必ず入れる |
| 結合のテスト（T-1b） | 密接に関係する部品の間の、データの流れと、受け渡すデータの中身を確かめる。本物の PostgreSQL を使うものは、リポジトリの読み書きと、表の制約を確かめる | 部品の間でデータを受け渡す処理ができたとき。リポジトリの読み書きと、表ができたときは、必ず |
| E2E テスト（T-3） | バックエンドからデータベースまでの全体の流れと、流し入れたデータが想定どおりにデータベースに書き込まれることを、合うデータと合わないデータで確かめる | 重要な処理か、主な部品に関わる流れができたとき |
| 画面の自動テスト（T-4） | 画面の操作から API とデータベースまでがつながり、仕様で決めた画面の動きになることを確かめる。分岐は数えない（K-3 で分岐を数えるのは Java だけ） | 画面か、画面のプログラムの処理ができたとき（画面のプログラムの処理には、単体のテストも入れる） |

- 単体のテストは、処理を持たないもの（まだない部品、データを入れるだけの部品、インターフェースだけの部品）には要らない。層の決まりのテスト（T-2）は、まだ実装がない層を調べない。壊す役（壊れる前提でテストを書く AI の役）が単体の段で試さないクラスは、データを入れるだけのクラスなど、処理を持たないものだけである（ほかの段で確かめていることを理由に、壊す役が試す範囲は狭めない）。
- コードのプルリクエストごとに、検証役（作ったものが決めたとおりかを判定する AI の役）が、段ごとに、要るテストがあることを確かめる。手元の CI（作業の中で、手元でテストを流す確かめ）で流したテストの名前と件数は、検証役が判定のときに見る。GitHub の CI の記録では、相談役（開発の進め方で決めた AI の役）が、流す決まり（「CI で流す時」）のテストが実行され、件数が 0 でないことを見る。単体のテスト（画面のプログラムのものを含む）と、H2 を使う結合のテストは、どの回の CI でも流れるので、どの時も見る。本物の PostgreSQL を使う結合のテストと E2E テストは、流す決まりの変更（影響しない場所の外のファイルを変えるプルリクエスト）のときだけ見る。文書や守りだけの変更では流れないので、0件でも問題としない。相談役が「マージできます」と伝えないのは、流す決まりのテストが0件のときと、CI の記録を読めないときである。画面の自動テストは CI で流さないので、実行と件数は、公開の前の確認と、画面が変わる載せ直しの確認で、手元の結果により確かめる。
- 機械で確かめられるところは、機械で確かめる（決めた置き場所の外にクラスを置くと失敗する層の決まりのテスト、テストの記録がないと失敗する CI の手順）。

## 公開の前の確認（T-5）

この資料で「責任者」とは、このシステムを公開してよいかを決める人をいう。「相談役」は、開発の進め方で決めた AI の役である。

### 順番

1. **(a)** Cloud Run に、「だれでも呼べる」を切った状態で載せる（外の人は使えない）。
2. **(b)** その状態で、下の確認 1〜5 を行う。ただし、5 の初めの自動のテスト（`./mvnw verify -Pscreen`）は手元で流すもので、責任者が画面で触る（1 と 5）より前に流す。
3. **(c)** 問題がなければ、「だれでも呼べる」にして公開する。

HSTS と Secure が付いているかは、[処理の設計書](../04-design/processing.md)のとおり、(b) で確かめる。

### 確認すること

1. **画面で通す。** 責任者が、画面で「申請 → 承認 → メールが届く」を通す。決めた宛先（試験用のアドレスにする）に届くことと、本文でだれの申請かが分かることを確かめる（試運転の終わりの条件）。「だれでも呼べる」を切った状態で、責任者が画面に入る方法は、下の「切った状態のアプリへの入り方」による。
2. **届かなかった知らせを送り直す。** 次の順で、送り直しを1回見る。
   - 画面のサービスの側の知らせの宛先だけを、一時的に、形は正しいが届けられないアドレス（説明の例に使うために予約された `example.com` のアドレス）にする。ジョブの側の宛先は変えない。
   - 申請を1件承認し、知らせを1回失敗させる。承認そのものは成立する。知らせを送れなかったことは、記録で確かめる。
   - 宛先を戻し、戻ったことを、設定の読み戻しで確かめる。見るのは、秘密の名前と版だけで、値は見ない。
   - 宛先が戻ったことを確かめてから、失敗させた時刻の次の10分の区切りを過ぎたあとに、Cloud Scheduler（ジョブを起こす仕組み）の予定を手で実行して、ジョブを起こす。知らせが、決めた宛先に届くことを確かめる。Cloud Scheduler がジョブを起こせることの確かめを兼ねる。
3. **守りの確認。** 相談役が行って、報告する。
   - 応答のヘッダー（応答に付く指定）。HSTS、Content-Security-Policy、ログインの状態の Cookie の Secure・HttpOnly・SameSite=Lax が付いていること。確かめ方は、下の「応答のヘッダーの確かめ方」による。
   - 暗号化していないアドレス（`http://`）で開いても、暗号化したアドレス（`https://`）に移ること。確かめ方は、下の「応答のヘッダーの確かめ方」による。
   - 部品（Spring Security）が初めから付けるセキュリティヘッダー（X-Content-Type-Options、X-Frame-Options、Cache-Control など）を外していないこと。
   - 記録が Cloud Logging（記録をためるサービス）に残ること。
   - ジョブを、だれでも起こせる状態でないこと。
   - Google Cloud の守りの設定。設定を読み戻して、次の3つを確かめる（値は[構成図](../04-design/architecture.md)のとおり）。
     - 2つのアカウント（アプリ用、Scheduler 用）の役割が、構成図の「アカウントと役割」の表のとおりであること。アプリ用のアカウントにジョブを起こす権限がないことと、Scheduler 用のアカウントの権限がこのジョブ1つを起こすものだけであること（プロジェクトの全体に付いていないこと）も確かめる。
     - サービスとジョブに渡す秘密が、Secret Manager（秘密を預かるサービス）の版を固定した参照で、それぞれに要るものだけであること。
     - 知らせの宛先の秘密が、サービスとジョブの両方に渡っていること。
4. **載せ方の確認。** 資料と手元で分かったことは、[構成図](../04-design/architecture.md)の「公開の前に確かめること」にある。Cloud Run の上では、次を確かめる。
   - ジョブが、サービスと同じアプリのまとまり（コンテナのイメージ。アプリを動かすのに要るものをひとまとめにしたもの）で実行でき、終わること。
   - サービスとジョブが、Neon（データベース）につながること。
   - ジョブの実際の料金のかかり方（請求の画面）。
   - 設定を読み戻して、次を確かめる（値は[構成図](../04-design/architecture.md)のとおり）。
     - サービスの台の数の上限が、1台になっていること。
     - サービスとジョブが、同じイメージを使っていること。
     - 接続の数の上限が、サービスは 5、ジョブは 2 であること。
     - サービスとジョブの接続先の指定が、直接の接続先で、`sslmode=verify-full` と `sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory` を含み、利用者とパスワードを含まないこと。読み戻した接続先の値は、Issue、プルリクエスト、資料、作業の記録に写さない。
     - サービス、ジョブ、Cloud Scheduler の予定、Artifact Registry（コンテナのイメージの置き場所）の地域が、シンガポールであること。
     - Cloud Scheduler の予定が1つで、時間帯が日本時間、時刻が1日1回の午前4時で、やり直しが0回であること。
     - ジョブのやり直しの回数が3回、1回の実行の時間の上限が10分であること。
   - Neon の側の設定は、責任者が画面で確かめる。
     - 地域がシンガポールで、版が PostgreSQL 18 であること。
     - プロジェクトに入れる人が、責任者だけであること。
     - 責任者のアカウントで、2段階の確認が有効なこと。
   - しばらく置いてデータベースが眠ったあと（無料プランは、5分使わないと眠る）の、最初の操作がエラーにならないことを確かめる。あわせて、サービスが接続を開いたままのときに、データベースが眠るかを見る。ジョブも、しばらく置いたあとに起こして、終わりの番号 0 で終わることを確かめる。
5. **画面ごとの表示の決まり。**
   - 先に、手元で `./mvnw verify -Pscreen` を実行し、画面の自動テスト（T-4）を E2E テストと一緒に流す。手元で PostgreSQL を立て、T-4 の手順で取ったブラウザーを使う。これは、責任者が画面で触る（上の 1 と、この 5）より前に行う。失敗が1つでもあれば、公開に進まない。
   - 次に、責任者が、S-1〜S-5 の表示の決まり（例: 両方の役割を持つ人に、自分の申請の承認の操作を出さない）を、画面で触って確かめる。

本物のメールは、この確認で決めた宛先（試験用のアドレス）へ送るときと、公開のあとに決めた宛先へ送るときだけ使う（上の 2 の失敗させる1回は、メール送信のサービスが拒むので、届かない）。一度失敗してあとで送れる流れは、本物では上の 2 で1回見る。送り直しの細かい動き（回数、次に送る時刻、「送れない」になること）は、テスト（T-1、T-1b、T-3）で、メール送信の偽の部品を使って確かめる。

### 切った状態のアプリへの入り方

「だれでも呼べる」を切った状態では、本人であることを示さない要求は、アプリに届かない。そこで、中継（手元のパソコンから Google Cloud のアプリにつなぐ通り道）を使う。

- 相談役が、確認の画面を通して、`gcloud run services proxy` で中継を立てる。中継は、手元の `http://localhost:8080` で待ち、ログインしている人の資格を付けて、Cloud Run に要求を渡す。責任者は、そのアドレスをブラウザーで開く。使う人には、Cloud Run Invoker の役割が要る。[認証の手引き](https://docs.cloud.google.com/run/docs/authenticating/developers)には、"This is the recommended way to test privately a website or API in your browser." とある。
- 中継は、手元（localhost）からだけ呼べることを確かめ、確認が終わったら、すぐ止める。
- 手引きの中継の例は、Linux、macOS、WSL（Windows の中で Linux を動かす仕組み）、cygwin（Windows で Linux 風の道具を使う仕組み）を前提にしている。Windows で中継が動くかは、そのときに試す。動かなければ、WSL を使うか、別の方法を提案する。

### 応答のヘッダーの確かめ方

中継を通すと、アプリに届く要求が、暗号化ありの扱いになるかが分からない（公式の資料に書かれていない）。そのため、応答のヘッダーは中継を通さずに確かめる。

- 相談役が、アプリの本当のアドレス（`https://…run.app`）に、本人であることを示す一時的な文字列（認証トークン）を付けて、要求を送る。付け方は、[認証の手引き](https://docs.cloud.google.com/run/docs/authenticating/developers)の "Authorization: Bearer $(gcloud auth print-identity-token)" による。
- 認証トークンの値は、会話にも、記録にも、ファイルにも出さない。送った側のヘッダーを表示する方法（curl の `-v`、`--trace`）は使わず、応答のヘッダーだけを出す（`-sS -D -` や `-I`）。
- 暗号化していないアドレス（`http://…run.app`）には、認証トークンを付けずに要求を送り、`https://` に移す応答が返るかだけを見る（暗号化していない通信で、認証トークンが流れないようにするため）。[HTTPS の呼び出しの手引き](https://docs.cloud.google.com/run/docs/triggering/https-request)には、"Cloud Run redirects all HTTP requests to HTTPS but terminates TLS before they reach your web service." とある。
- Cloud Run が `X-Forwarded-Proto`（手前で暗号化を外したことを伝えるヘッダー）を付けることと、HSTS を付けることは、読んだ公式の資料に書かれていない。応答のヘッダーを見て確かめる。

## 載せ直しの確認（T-5）

公開しているアプリを、新しい版に載せ直すときに確かめる。順番、戻し方、失敗したときにすることは、[構成図](../04-design/architecture.md)の「載せ直し」による。公開の前の確認の決まりは、そのまま残る。

### 手元で行うこと（載せ直す前）

1. **表の変え方の決まり。** [テーブル定義書](../04-design/tables.md)の「表の変え方」のとおりに変えたことを、前の版と新しい版を、同じデータベースで順に動かして確かめる。使い捨ての PostgreSQL 18 と、前の版と新しい版のコンテナのイメージを使い、「前の版 → 新しい版 → 前の版 → 新しい版」の順に起動する。それぞれの版で、ログイン、申請、承認、却下、一覧、詳細が動くことと、ジョブを1回動かして終わりの番号 0 で終わることを確かめる。前の版で書いたデータと、新しい版で書いたデータを、もう一方の版で扱えることも確かめる（申請した日時では、前の版で出した申請が、新しい版で「記録なし」と出る）。メールは送らない設定で行う。
2. **画面の自動テスト。** 画面が変わるときは、手元で `./mvnw verify -Pscreen` を実行し、画面の自動テスト（T-4）を流す。失敗が1つでもあれば、載せ直しに進まない。

### Cloud Run の上で行うこと

1. **載せ直しの順番。** 構成図の順番（サービス → 画面で確かめる → ジョブ）で、イメージをダイジェストで指定して載せ直す。前からある申請と、新しく出した申請が、画面で決めたとおりに出ることを確かめる。ジョブを替えたら、ジョブを1回起こして、終わりの番号 0 で終わることを確かめる。
2. **設定。** 載せ直しの前と後で、サービスとジョブの設定を読み戻して比べ、イメージのほかは変わっていないことを確かめる。読み戻した接続先などの値は、Issue、プルリクエスト、資料、作業の記録に写さない。
3. **戻し方。** 構成図の戻し方で前の版に戻し、申請と承認ができることを確かめる。そのあと、もう一度新しい版に替え、最新の版に通信を向けて、動くことを確かめる。

### 失敗したとき

新しい版が起動しないなどの失敗は、起きたときだけ、構成図の「失敗したとき」のとおりにして確かめる。わざと起こして確かめることはしない。

## 対応表

仕様と設計の各項目を、どの段のテストで確かめるかを示す。テストの名前は、実装の段で埋める。

T-1 には、H2 を使う結合のテストも含めて書いている。画面のプログラムの単体のテストも、T-1 である。本物の PostgreSQL を使う結合のテストは、T-1b と書く。

### 機能の要件

| 番号 | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| F-1 | 申請者が、金額と内容を示して申請できる | T-1、T-3、T-5 | `ApplicationServiceTest.appliesAsLoggedInUser`、`ApplicationFlowIntegrationTest.appliesAsLoggedInUserAndIgnoresOtherItems`、`ApplicationFlowIT.applyListAndDetail` |
| F-2 | 承認者が、申請中の申請を確かめて、承認か却下ができる | T-1、T-1b、T-3、T-5 | `ApplicationServiceTest.listsPendingExceptOwn`、`ApplicationFlowIntegrationTest.listsPendingApplicationsOfOthers`、`ApplicationRepositoryIT.readsOnlyPendingApplicationsOfOthers`、`ApplicationServiceTest.approverSeesPendingApplicationOfOthers`、`ApplicationFlowIntegrationTest.approverSeesDetailOnlyWhilePending`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers` |
| F-3 | 申請者が、自分の申請の状態を確かめられる | T-1、T-1b、T-3 | `ApplicationServiceTest.listsOwnApplications`、`ApplicationServiceTest.showsOwnDetail`、`ApplicationFlowIntegrationTest.listsOnlyOwnApplications`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationRepositoryIT.readsOnlyOwnApplications` |
| F-4 | 状態は申請中で始まり、承認済みか却下にだけ変わる | T-1、T-1b、T-3 | `ApplicationServiceTest.appliesAsLoggedInUser`、`ApplicationFlowIntegrationTest.appliesAsLoggedInUserAndIgnoresOtherItems`、`ApplicationSchemaIT.rejectsInvalidValues`、`ApplicationRepositoryIT.insertsAndReturnsId`、`ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers`、`ApplicationFlowIntegrationTest.refusalsChangeNothing` |
| F-5 | 承認か却下が決まったら、決めた宛先にメールで知らせる | T-1、T-1b、T-3、T-5 | `NotificationServiceTest.buildsMailText`、`ResendMailSenderTest.passesValuesAsPlainText`、`NotificationFlowIntegrationTest.approveAndRejectSendOneNotificationEach`、`NotificationFlowIT.approveAndRejectSendNotification`、`NotificationRepositoryIT.readsMailSource`、`ResendMailSenderTest.everyMailGoesOnlyToTheGivenAddress`、`MailConfigTest.configuredValuesAreUsedAsDestinationAndSender`、`MailSwitchIntegrationTest.everyNotificationGoesOnlyToConfiguredAddress` |
| F-6 | 知らせが送れなくても、承認と却下は成立する | T-1、T-3、T-5 | `NotificationServiceTest.repositoryFailuresDoNotPropagateAfterDecision`、`NotificationServiceTest.senderExceptionIsTreatedAsNotSent`、`NotificationFlowIntegrationTest.sendFailureStillSucceeds`、`NotificationFlowIntegrationTest.recordingFailureStillSucceeds`、`NotificationFlowIT.failsOnceThenSentByJob` |
| F-7 | 届かなかった知らせを、あとで知らせ直す | T-1、T-1b、T-3、T-5 | `NotificationFlowIntegrationTest.retriesEveryTenMinutesUntilSeventhFailure`、`NotificationFlowIT.failsOnceThenSentByJob`、`JobStartupIntegrationTest.runsOnceWithoutServer`、`NotificationRepositoryIT.writesResults` |
| F-8 | 自分の申請は、自分で承認も却下もできない | T-1、T-1b、T-3 | `ApplicationServiceTest.refusesInDecidedOrder`、`ApplicationFlowIntegrationTest.refusalsChangeNothing`、`ApplicationFlowIT.refusedDecisionsChangeNothing`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers` |
| F-9 | 扱った承認者と日時を残し、申請者も見られる | T-1、T-1b、T-3 | `ApplicationServiceTest.listsOwnApplications`、`ApplicationFlowIntegrationTest.listsOnlyOwnApplications`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationRepositoryIT.readsOnlyOwnApplications`、`ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers` |
| F-10 | 申請した日時を残し、その申請を見られる人は、それも見られる（見られない人には、申請そのものを返さない） | T-1、T-1b、T-3、T-4、T-5 | `ApplicationServiceTest.appliesAsLoggedInUser`、`ApplicationServiceTest.listsOwnApplications`、`ApplicationServiceTest.listsPendingExceptOwn`、`ApplicationServiceTest.showsOwnDetail`、`ApplicationFlowIntegrationTest.appliedAtIsReturnedInListsAndDetail`、`ApplicationFlowIntegrationTest.hiddenAndMissingApplicationsLookTheSame`、`ApplicationFlowIntegrationTest.listsOnlyOwnApplications`、`ApplicationFlowIntegrationTest.listsPendingApplicationsOfOthers`、`ApplicationFlowIntegrationTest.approverSeesDetailOnlyWhilePending`、`ApplicationRepositoryIT.readsOnlyOwnApplications`、`ApplicationRepositoryIT.readsOnlyPendingApplicationsOfOthers`、`ApplicationFlowIT.applyListAndDetail`、`ContentScreenIT.listsAndDetailShowDecidedItems`、`FlowScreenIT.applyLogoutDecideAndSeeResult` |

### 業務ルール

| 番号 | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| BR-1 | 申請の状態の移り方 | T-1、T-1b、T-3 | `ApplicationFlowIntegrationTest.appliesAsLoggedInUserAndIgnoresOtherItems`、`ApplicationSchemaIT.rejectsInvalidValues`、`ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers`、`ApplicationFlowIntegrationTest.refusalsChangeNothing`、`ApplicationFlowIT.concurrentDecisionsDecideOnlyOnce` |
| BR-2 | 承認と却下は、承認者の役割を持つ人だけ | T-1、T-3 | `ApplicationFlowIntegrationTest.approverEntriesCheckForgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`SecurityErrorHandlersTest.roleRestrictedEntriesReturnE3` |
| BR-3 | 自分の申請は、承認も却下もできない | T-1、T-1b、T-3 | `ApplicationServiceTest.refusesInDecidedOrder`、`ApplicationFlowIntegrationTest.refusalsChangeNothing`、`ApplicationFlowIT.refusedDecisionsChangeNothing`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers`、`ApplicationServiceTest.listsPendingExceptOwn`、`ApplicationFlowIntegrationTest.listsPendingApplicationsOfOthers`、`ApplicationRepositoryIT.readsOnlyPendingApplicationsOfOthers` |
| BR-4 | 両方の役割を持てる | T-1、T-3 | `LoginServiceTest.successReturnsUserAfterMatchingThenRecording`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout`、`ApplicationFlowIntegrationTest.roleDecidesWhichEntriesCanBeUsed`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationFlowIntegrationTest.approverSeesDetailOnlyWhilePending`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIntegrationTest.refusalsChangeNothing` |
| BR-5 | 知らせが届かないときの扱い（成立、知らせ直し、回数の上限） | T-1、T-1b、T-3、T-5 | `NotificationFlowIntegrationTest.sendFailureStillSucceeds`、`NotificationFlowIntegrationTest.retriesEveryTenMinutesUntilSeventhFailure`、`NotificationRepositoryIT.writesResults`、`NotificationFlowIT.failsOnceThenSentByJob` |
| BR-6 | 取り消しと直しはできない（その API と操作がない） | T-1、T-3、T-5 | `ApplicationFlowIntegrationTest.changeMethodsAreDenied`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`ApplicationFlowIntegrationTest.refusalsChangeNothing` |
| BR-7 | 他人の申請は、見ることも変えることもできない（承認者の例外を除く） | T-1、T-1b、T-3 | `ApplicationServiceTest.hiddenDetailIsEmptyAndRecorded`、`ApplicationFlowIntegrationTest.hiddenAndMissingApplicationsLookTheSame`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationRepositoryIT.readsOnlyOwnApplications`、`ApplicationServiceTest.approverSeesPendingApplicationOfOthers`、`ApplicationFlowIntegrationTest.approverSeesDetailOnlyWhilePending`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.readsOnlyPendingApplicationsOfOthers`、`ApplicationServiceTest.listsPendingExceptOwn`、`ApplicationFlowIntegrationTest.listsPendingApplicationsOfOthers` |

### 非機能の要件

| 番号 | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| N-1 | ログインした人だけが使える | T-1、T-3、T-4 | `AuthFlowIntegrationTest.forgedCheckComesBeforeLoginCheck`、`AuthFlowIntegrationTest.unlistedUrlsAreDenied`、`LoginFlowIT.unlistedUrlsAreDeniedAndErrorsKeepTheirShape`、`ApplicationFlowIntegrationTest.forgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`ApplicationFlowIntegrationTest.approverEntriesCheckForgedThenLoginThenRole`、`ApplicationFlowIT.forgedAndAnonymousDecisionsChangeNothing`、`ScreenFileIntegrationTest.unlistedFilesAreDenied`、`AccessScreenIT.anonymousMovesToLogin`、`AccessScreenIT.expiredSessionMovesToLogin` |
| N-2 | やり取りの中身を暗号化する。データベースへの通信はインターネットを通るので、接続先の指定の暗号化も読み戻して確かめる | T-5 | |
| N-3 | 知らせ直しを、決まった間隔で行う | T-1、T-3、T-5 | `NotificationServiceTest.nextSendAtIsFirstBoundaryStrictlyAfter`、`NotificationFlowIntegrationTest.retriesEveryTenMinutesUntilSeventhFailure`、`NotificationFlowIT.failsOnceThenSentByJob` |
| N-4 | 続けて失敗するとログインできない。ログアウトと操作しないときに、ログインの状態を消す | T-1、T-3 | `LoginAttemptServiceTest.fifthFailureLocksAndResetsCount`、`LoginTimeIntegrationTest.locksForFifteenMinutesAfterFiveFailures`、`SessionExpiryIntegrationTest.expiresAt30Minutes`、`AuthFlowIntegrationTest.loginMeLogout`、`LoginFlowIT.repeatedFailuresLockWithSameResponse`、`LoginFlowIT.sessionUnusedFor30MinutesIsNotAccepted`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout` |

### API

| 番号 | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| API-1 | ログイン | T-1、T-3 | `AuthControllerTest.successCreatesNewSessionWithToken`、`AuthFlowIntegrationTest.loginMeLogout`、`AuthFlowIntegrationTest.loginWhileLoggedInSucceedsAndReplacesState`、`AuthFlowIntegrationTest.failedLoginWhileLoggedInKeepsState`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout`、`AuthFlowIntegrationTest.wrongContentTypeHasNoBody` |
| API-2 | ログアウト | T-1、T-3 | `AuthFlowIntegrationTest.loginMeLogout`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout` |
| API-3 | 自分の表示の名前と役割 | T-1、T-3 | `AuthFlowIntegrationTest.loginMeLogout`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout` |
| API-4 | 経費の申請 | T-1、T-3 | `ApplicationFlowIntegrationTest.appliesAsLoggedInUserAndIgnoresOtherItems`、`ApplicationFlowIntegrationTest.writeFailureReturnsOnlyInquiryNumber`、`ApplicationFlowIT.applyListAndDetail` |
| API-5 | 自分の申請の一覧 | T-1、T-3 | `ApplicationServiceTest.listsOwnApplications`、`ApplicationFlowIntegrationTest.listsOnlyOwnApplications`、`ApplicationFlowIT.applyListAndDetail` |
| API-6 | 申請中の申請の一覧 | T-1、T-1b、T-3 | `ApplicationServiceTest.listsPendingExceptOwn`、`ApplicationFlowIntegrationTest.listsPendingApplicationsOfOthers`、`ApplicationRepositoryIT.readsOnlyPendingApplicationsOfOthers`、`ApplicationFlowIT.applyDecideAndSeeResult` |
| API-7 | 申請の詳細 | T-1、T-1b、T-3 | `ApplicationFlowIntegrationTest.listsOnlyOwnApplications`、`ApplicationFlowIntegrationTest.hiddenAndMissingApplicationsLookTheSame`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationServiceTest.approverSeesPendingApplicationOfOthers`、`ApplicationFlowIntegrationTest.approverSeesDetailOnlyWhilePending`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.readsOnlyPendingApplicationsOfOthers` |
| API-8 | 承認 | T-1、T-1b、T-3 | `ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers`、`ApplicationFlowIntegrationTest.handleFailureReturnsOnlyInquiryNumber`、`ApplicationFlowIT.concurrentDecisionsDecideOnlyOnce`、`ApplicationFlowIT.handleFailureReturnsOnlyInquiryNumber`、`ApplicationFlowIT.decisionIgnoresAnyBody`、`ApplicationFlowIT.decisionBodyLimit`、`ApplicationFlowIntegrationTest.refusalsChangeNothing` |
| API-9 | 却下 | T-1、T-1b、T-3 | `ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers`、`ApplicationFlowIntegrationTest.handleFailureReturnsOnlyInquiryNumber`、`ApplicationFlowIT.concurrentDecisionsDecideOnlyOnce`、`ApplicationFlowIT.handleFailureReturnsOnlyInquiryNumber`、`ApplicationFlowIT.decisionIgnoresAnyBody`、`ApplicationFlowIntegrationTest.refusalsChangeNothing` |
| API-10 | CSRF トークンの受け取り | T-1、T-3 | `AuthFlowIntegrationTest.csrfTokenResponseHasTokenAndHeaderName`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout` |

### エラー

確かめる順（E-9、E-1、E-2、E-3、E-4、E-5、E-6）も、条件が重なる場合で確かめる。

| 番号 | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| E-1 | CSRF とみなしたら 403。何も変えない | T-1、T-3 | `SecurityErrorHandlersTest.csrfFailureReturnsE1`、`AuthFlowIntegrationTest.missingOrWrongTokenIsRejectedWithoutChange`、`AuthFlowIntegrationTest.forgedCheckComesBeforeLoginCheck`、`LoginFlowIT.requestWithoutTokenChangesNothing`、`ApplicationFlowIntegrationTest.forgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`ApplicationFlowIntegrationTest.approverEntriesCheckForgedThenLoginThenRole`、`ApplicationFlowIT.forgedAndAnonymousDecisionsChangeNothing` |
| E-2 | ログインしていないと 401 | T-1、T-3 | `SecurityErrorHandlersTest.entryPointReturnsE2`、`AuthFlowIntegrationTest.forgedCheckComesBeforeLoginCheck`、`LoginFlowIT.unlistedUrlsAreDeniedAndErrorsKeepTheirShape`、`ApplicationFlowIntegrationTest.forgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`ApplicationFlowIntegrationTest.approverEntriesCheckForgedThenLoginThenRole`、`ApplicationFlowIT.forgedAndAnonymousDecisionsChangeNothing` |
| E-3 | 役割が足りないと 403 | T-1、T-3 | `SecurityErrorHandlersTest.roleRestrictedEntriesReturnE3`、`ApplicationFlowIntegrationTest.roleDecidesWhichEntriesCanBeUsed`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`ApplicationFlowIntegrationTest.approverEntriesCheckForgedThenLoginThenRole` |
| E-4 | 申請がないか、見る権限がないと 404 | T-1、T-3 | `ApplicationServiceTest.hiddenDetailIsEmptyAndRecorded`、`ApplicationFlowIntegrationTest.hiddenAndMissingApplicationsLookTheSame`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationServiceTest.refusesInDecidedOrder`、`ApplicationServiceTest.zeroUpdatedRowsIsNotFound`、`ApplicationFlowIntegrationTest.refusalsChangeNothing`、`ApplicationFlowIT.refusedDecisionsChangeNothing`、`ApplicationFlowIT.concurrentDecisionsDecideOnlyOnce` |
| E-5 | 申請中でない申請の承認か却下は 409 | T-1、T-3 | `ApplicationServiceTest.refusesInDecidedOrder`、`ApplicationFlowIntegrationTest.refusalsChangeNothing`、`ApplicationFlowIT.refusedDecisionsChangeNothing` |
| E-6 | 自分の申請の承認か却下は 403 | T-1、T-3 | `ApplicationServiceTest.refusesInDecidedOrder`、`ApplicationFlowIntegrationTest.refusalsChangeNothing`、`ApplicationFlowIT.refusedDecisionsChangeNothing` |
| E-7 | 入力が正しくないと 400 | T-1、T-3 | `LoginRequestTest.loginRequestReportsInvalidFields`、`LoginRequestTest.loginRequestAcceptsBoundaries`、`AuthFlowIntegrationTest.invalidInputReturnsFieldNamesOnlyAndIsNotCounted`、`AuthFlowIntegrationTest.lengthLimitsAreCountedInCodePoints`、`AuthFlowIntegrationTest.spacesAreNotTrimmed`、`InputRulesTest.spaceRangeIncludesNoBreakSpaces`、`InputRulesTest.unpairedSurrogateIsDetected`、`AuthFlowIntegrationTest.unreadableOrNullBodyIsInvalidInput`、`AuthFlowIntegrationTest.nonTextValuesAreInvalidInputAndNotCounted`、`AuthFlowIntegrationTest.unpairedSurrogateIsInvalidInputAndNotCounted`、`ApplicationServiceTest.rejectsInvalidValues`、`ApplicationFlowIntegrationTest.rejectsInvalidInput`、`ApplicationFlowIT.invalidInputIsNotWritten` |
| E-8 | ログインの失敗は、理由にかかわらず同じ 401 | T-1、T-3 | `AuthFlowIntegrationTest.failureResponsesAreTheSame`、`LoginFlowIT.repeatedFailuresLockWithSameResponse` |
| E-9 | 本文が上限を超えると、ログインと CSRF トークンの確かめより前に 413。大きさを知らせる送り方でも知らせない送り方でも同じで、本文を全部は読まず、何も変えない。ほかの応答と同じセキュリティヘッダーが付く。断ったあとも正しい要求を扱える | T-1、T-3 | `RequestSizeLimitFilterTest.declaredOverLimitIsRefusedWithoutReading`、`RequestSizeLimitFilterTest.unknownLengthReadsAtMostOneByteOverLimit`、`LoginFlowIT.oversizedIsRefusedBeforeLoginAndForgeryChecks`、`LoginFlowIT.oversizedIsRefusedBeforeWholeBodyArrives`、`LoginFlowIT.oversizedResponseHasSameSecurityHeaders`、`LoginFlowIT.brokenChunkResponseHasSameSecurityHeaders`、`RequestSizeLimitFilterTest.securityHeadersAreSetBeforeReadingChunkedBody`、`ApplicationFlowIT.applicationBodyLimit` |

### 守りの作り

番号は、設計の段の [Issue #11](https://github.com/doryu0-04092/workflow-trial/issues/11) の本文で付けたものである。中身は、[処理の設計書](../04-design/processing.md)の、それぞれに当たる節にある（処理の設計書には、この番号は書いていない）。

| 番号 | 中身 | 段 | テストの名前 |
|---|---|---|---|
| G-1 | ログインの照合の時間と応答を同じにする（W-2） | T-1、T-3 | `LoginServiceTest.unknownNameStillMatchesOnceWithDummyHash`、`LoginServiceTest.wrongPasswordAndLockedMatchOnce`、`AuthFlowIntegrationTest.failureResponsesAreTheSame`、`LoginFlowIT.repeatedFailuresLockWithSameResponse` |
| G-2 | Cookie の指定と、暗号化した通信の指定 | T-1、T-5 | `AuthFlowIntegrationTest.sessionCookieAttributes`、`AuthFlowIntegrationTest.securityHeadersAndNoCors` |
| G-3 | ほかのサイトに応答を読ませない | T-1 | `AuthFlowIntegrationTest.securityHeadersAndNoCors` |
| G-4 | 予期しないエラーで内部の情報を出さない | T-1、T-3 | `ErrorRecorderTest.writesTypeAndPlaceButNotMessage`、`LoginTimeIntegrationTest.failureToUpdateCountIsUnexpectedErrorAndMakesNoSession`、`ApplicationFlowIntegrationTest.handleFailureReturnsOnlyInquiryNumber`、`ApplicationFlowIT.handleFailureReturnsOnlyInquiryNumber` |
| G-5 | 扱った承認者と日時を残す | T-1、T-1b、T-3 | `ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers` |
| G-6 | ログインの前の状態を大量に作られることは受け入れる（受け入れる理由のうち、中身が CSRF トークンだけで、操作しなければ使えなくなることを確かめる） | T-1 | `SessionExpiryIntegrationTest.stateBeforeLoginAlsoExpiresAndHoldsOnlyToken` |
| G-7 | わざと失敗を重ねてログインできなくする嫌がらせは受け入れる（ログインできない間の失敗で期限が延びず、期限のあとはログインできることを確かめる） | T-1、T-3 | `LoginAttemptServiceTest.lockedDoesNotChangeAnything`、`LoginTimeIntegrationTest.locksForFifteenMinutesAfterFiveFailures`、`LoginFlowIT.repeatedFailuresLockWithSameResponse` |
| G-8 | 操作の記録を残す。記録に書かないもの（パスワード、CSRF トークン、ログインの状態の番号、API の鍵、メールアドレス、申請の内容、打ち込まれたログインの名前、起動を止めるときの利用する人の一覧の中身）が記録に出ないことは、記録を捕まえて確かめる。知らせの記録に、表示の名前と金額が出ないことも確かめる | T-1、T-3、T-5 | `OperationLogTest.writesUserNumberAndOperation`、`AuthFlowIntegrationTest.operationsAreRecordedWithoutSecrets`、`StartupIntegrationTest.brokenItemStopsStartupWithoutLoggingContent`、`StartupIntegrationTest.unreadableListStopsStartupWithoutLoggingContent`、`OperationLogTest.writesApplicationOperations`、`SecurityErrorHandlersTest.unreadableNumberIsNotWritten`、`ApplicationFlowIntegrationTest.operationsAreRecordedWithoutContentOrTypedText`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`OperationLogTest.writesDecisionOperations`、`ApplicationFlowIntegrationTest.decisionOperationsAreRecorded`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationFlowIT.refusedDecisionsChangeNothing`、`ApplicationFlowIT.forgedAndAnonymousDecisionsChangeNothing`、`OperationLogTest.writesNotificationOperations`、`NotificationFlowIntegrationTest.logsResultsWithoutAddressOrContent`、`NotificationFlowIT.approveAndRejectSendNotification`、`MailSwitchIntegrationTest.keyValueIsNotLogged`、`OperationLogTest.writesOversizedOperations`、`RequestSizeLimitFilterTest.declaredOverLimitIsRefusedWithoutReading`、`ApplicationFlowIT.applicationBodyLimit` |

### 設計の値

| 決めること | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| ログインの失敗 | 続けて5回で15分ログインできない。成功で回数が0に戻る。ログインできない間の失敗は数えない | T-1、T-3 | `LoginAttemptServiceTest.fourthFailureCounts`、`LoginAttemptServiceTest.fifthFailureLocksAndResetsCount`、`LoginAttemptServiceTest.lockedDoesNotChangeAnything`、`LoginAttemptServiceTest.deadlineItselfIsNotLocked`、`LoginTimeIntegrationTest.locksForFifteenMinutesAfterFiveFailures`、`LoginTimeIntegrationTest.successResetsFailureCount`、`LoginFlowIT.repeatedFailuresLockWithSameResponse`、`LoginFlowIT.concurrentFailuresAreCountedOneByOne` |
| しばらく操作しないとき | 30分でログインの状態が使えなくなる。画面のファイルの読み込みでは延びず、API の呼び出しで延びる | T-1、T-3 | `SessionExpiryIntegrationTest.remainsAt29Minutes59Seconds`、`SessionExpiryIntegrationTest.expiresAt30Minutes`、`LoginFlowIT.sessionUnusedFor30MinutesIsNotAccepted`、`ScreenFileIT.loggedInReadingScreenFilesDoesNotTouchSession` |
| 知らせ直し | 6回まで（合計7回）。次に送る時刻は、10分の区切り | T-1、T-1b、T-5 | `NotificationServiceTest.failureWritesNextTimeAndRecordsGivingUp`、`NotificationFlowIntegrationTest.retriesEveryTenMinutesUntilSeventhFailure`、`NotificationRepositoryIT.writesResults` |
| パスワードの照合を同時に行う数 | 4件まで。超えた分は待つ | T-1 | `LimitedPasswordEncoderTest.atMostFourRunAtOnce`、`LimitedPasswordEncoderTest.permitIsReturnedWhenMatchingThrows` |
| Cloud Run のサービスの台の数の上限 | 1台（設定を読み戻す） | T-5 | |
| ログインしてからの最長の時間 | 置かない。操作を続けている間は、ログインの状態が続く | T-1 | `SessionExpiryIntegrationTest.noMaximumLifetimeWhileUsed` |
| 金額の上限 | 1,000,000円は受け付け、超えると E-7 | T-1、T-1b、T-3 | `ApplicationServiceTest.acceptsBoundaries`、`ApplicationFlowIntegrationTest.rejectsInvalidInput`、`ApplicationSchemaIT.rejectsInvalidValues`、`ApplicationFlowIT.applyListAndDetail` |
| 内容の長さの上限 | 200文字は受け付け、超えると E-7 | T-1、T-1b、T-3 | `ApplicationServiceTest.acceptsBoundaries`、`ApplicationSchemaIT.rejectsInvalidValues`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationFlowIntegrationTest.rejectsInvalidInput` |
| アプリが一緒に送る数の上限 | 5件まで。残りは捨てない。ジョブはすべて送る | T-1、T-1b | `NotificationServiceTest.sendsNewOneFirstThenOthers`、`NotificationServiceTest.jobSendsEveryDueOnceAndContinuesAfterFailure`、`NotificationFlowIntegrationTest.sendsUpToFiveOldestDueWithNewOne`、`NotificationRepositoryIT.readsDueInOrder` |
| 要求の本文の上限 | 5,120 バイトは通し、5,121 バイトから E-9。バイトの数で数える。大きさを知らせない送り方も同じ境目。ログインと申請は、上限ちょうどの大きさなら断られない。承認と却下は、上限の中の本文を無視する | T-1、T-3 | `RequestSizeLimitFilterTest.declaredWithinLimitPassesAsIs`、`RequestSizeLimitFilterTest.unknownLengthWithinLimitIsPassedOn`、`LoginFlowIT.onlyDeclaredLengthReachesTheApplication`、`ApplicationFlowIntegrationTest.bodyWithoutLengthIsSavedAsSent`、`LoginFlowIT.loginBodyLimitIsCountedInBytes`、`ApplicationFlowIT.applicationBodyLimit`、`ApplicationFlowIT.decisionBodyLimit`、`ApplicationFlowIT.decisionIgnoresAnyBody` |
| 地域 | サービス、ジョブ、Cloud Scheduler の予定、Artifact Registry、Neon がシンガポール（設定の読み戻しと、Neon の画面） | T-5 | |
| ジョブを起こす時刻 | 予定は1つで、1日1回、日本時間の午前4時。時間帯は日本時間（設定を読み戻す） | T-5 | |
| ジョブのやり直しの回数と時間の上限 | やり直しは3回、1回の実行は10分まで。Cloud Scheduler の側のやり直しは0回（設定を読み戻す） | T-5 | |
| サービスとジョブのイメージ | 同じイメージを使う。載せ直しの間と、サービスだけを戻している間は、違ってよい（設定を読み戻す） | T-5 | |
| データベースの接続の数の上限 | サービスは 5、ジョブは 2（設定を読み戻す） | T-5 | |
| 接続先の指定 | 直接の接続先で、`sslmode=verify-full` と `sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory` があり、利用者とパスワードがない（設定を読み戻す） | T-5 | |
| データベースの版 | PostgreSQL 18（Neon の画面） | T-5 | |
| Neon に入れる人 | プロジェクトに入れる人は責任者だけで、責任者のアカウントの2段階の確認が有効（Neon の画面） | T-5 | |
| アカウントと役割 | 2つのアカウントの役割が、構成図の表のとおり。アプリ用には、ジョブを起こす権限がない。Scheduler 用の権限は、このジョブ1つを起こすものだけ（設定を読み戻す） | T-5 | |
| 秘密の渡し方 | サービスとジョブに、要る秘密だけを、Secret Manager の版を固定した参照で渡す。知らせの宛先は、両方に渡す（設定を読み戻す） | T-5 | |

### 申請した日時と、載せ直し

自動のテストで確かめられない決まりの行は、テストの名前の代わりに、確かめ方と段を書く。

| 決めたこと | 確かめること | 段 | テストの名前、または確かめ方 |
|---|---|---|---|
| 申請した日時の列と値 | `applied_at` は空を許し、初めの値がない。申請するときは、アプリの時計の値を必ず入れる。入力で送られた `appliedAt` は使わない | T-1、T-1b、T-3 | `ApplicationSchemaIT.appliedAtCanBeOmittedAndStaysEmpty`、`ApplicationServiceTest.appliesAsLoggedInUser`、`ApplicationFlowIntegrationTest.appliesAsLoggedInUserAndIgnoresOtherItems`、`ApplicationRepositoryIT.insertsAndReturnsId`、`ApplicationFlowIT.applyListAndDetail` |
| 前からあるデータ | 表を変えても、前からある申請、利用する人、知らせの中身が変わらず、申請した日時は空になる | T-1b | `AppliedAtMigrationIT.existingRowsAreUnchangedAndAppliedAtIsEmpty` |
| API の応答の `appliedAt` | API-5、API-6、API-7 の応答に ISO 8601 の UTC の文字列で返し、残っていなければ項目を置いて null にする。API-4 の応答には入れない | T-1、T-1b、T-3 | `ApplicationFlowIntegrationTest.appliedAtIsReturnedInListsAndDetail`、`ApplicationFlowIntegrationTest.applicationWithoutAppliedAtIsNullAndCanBeDecided`、`ApplicationFlowIntegrationTest.appliesAsLoggedInUserAndIgnoresOtherItems`、`ApplicationRepositoryIT.readsOnlyOwnApplications`、`ApplicationFlowIT.applyDecideAndSeeResult` |
| 画面の申請した日時 | S-2、S-4、S-5 に日本時間の `yyyy-MM-dd HH:mm` で出し、残っていなければ「記録なし」と出す。残っていない申請も、承認と却下ができる。項目がないか、日時として読めない応答は、読み込みの失敗にする。確かめの表示には出さない | T-1、T-4、T-5 | 下の「画面ごとの表示の決まり」の「申請した日時」の行 |
| 知らせのメールと記録の申請した日時 | 知らせのメールと記録には、申請した日時を書かない | T-1 | `NotificationFlowIntegrationTest.approveAndRejectSendOneNotificationEach`、`OperationLogTest.writesNotificationOperations` |
| 表の変え方の決まり | 前の版のアプリも動き続ける形で変える（[テーブル定義書](../04-design/tables.md)の「表の変え方」） | T-5 | 「載せ直しの確認」の「手元で行うこと」の 1（前の版と新しい版を、同じデータベースで順に動かす） |
| 載せ直しの順番 | サービス → 画面で確かめる → ジョブの順で、イメージはダイジェストで指定し、前後の設定がイメージのほかは変わらない | T-5 | 「載せ直しの確認」の「Cloud Run の上で行うこと」の 1 と 2 |
| 戻し方 | サービスは前の版に通信をすべて向け、ジョブは前のイメージに替え、データベースは戻さない。直した版を載せたら、最新の版に向け直す | T-5 | 「載せ直しの確認」の「Cloud Run の上で行うこと」の 3 |
| 失敗したとき | 通信が前の版に向いていることを読み戻して確かめ、原因を直してから載せ直す | T-5 | 失敗が起きたときだけ見る。わざとは起こさない（「載せ直しの確認」の「失敗したとき」） |

### 状態の移り方

| いまの状態と操作 | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| （なし）で申請する | 申請者が行い、申請中になる | T-1、T-3 | `ApplicationServiceTest.appliesAsLoggedInUser`、`ApplicationFlowIntegrationTest.appliesAsLoggedInUserAndIgnoresOtherItems`、`ApplicationFlowIntegrationTest.roleDecidesWhichEntriesCanBeUsed`、`ApplicationFlowIT.applyListAndDetail` |
| 申請中で承認する | 承認者（自分の申請を除く）が行い、承認済みになる | T-1、T-1b、T-3 | `ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers`、`ApplicationFlowIT.concurrentDecisionsDecideOnlyOnce` |
| 申請中で却下する | 承認者（自分の申請を除く）が行い、却下になる | T-1、T-1b、T-3 | `ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers`、`ApplicationFlowIT.concurrentDecisionsDecideOnlyOnce` |

表にない移り方（承認済みや却下からの変化など）が起きないことも、この3行のテストとあわせて確かめる。

### 役割ごとにできること

ログインしていない人、申請者、承認者のそれぞれで、できることと、できないことの両方を確かめる。

| すること | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| CSRF トークンを受け取る | だれでもできる | T-1、T-3 | `AuthFlowIntegrationTest.csrfTokenResponseHasTokenAndHeaderName`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout` |
| ログインする | ログインしていない人、申請者、承認者のだれでもできる（ログイン済みの人は、成功すれば状態と CSRF トークンが新しくなり、失敗すれば前の状態が残る） | T-1、T-3 | `AuthFlowIntegrationTest.loginMeLogout`、`AuthFlowIntegrationTest.loginWhileLoggedInSucceedsAndReplacesState`、`AuthFlowIntegrationTest.failedLoginWhileLoggedInKeepsState`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout` |
| ログアウトする | ログインした人だけができる | T-1、T-3 | `AuthFlowIntegrationTest.loginMeLogout`、`AuthFlowIntegrationTest.forgedCheckComesBeforeLoginCheck`、`LoginFlowIT.unlistedUrlsAreDeniedAndErrorsKeepTheirShape` |
| 自分の表示の名前と役割を確かめる | ログインした人だけができる | T-1、T-3 | `AuthFlowIntegrationTest.loginMeLogout`、`AuthFlowIntegrationTest.forgedCheckComesBeforeLoginCheck`、`LoginFlowIT.unlistedUrlsAreDeniedAndErrorsKeepTheirShape` |
| 経費の申請をする | 申請者だけができる | T-1、T-3 | `ApplicationFlowIntegrationTest.roleDecidesWhichEntriesCanBeUsed`、`ApplicationFlowIntegrationTest.forgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing` |
| 自分の申請の一覧を見る | 申請者だけができる | T-1、T-3 | `ApplicationFlowIntegrationTest.roleDecidesWhichEntriesCanBeUsed`、`ApplicationFlowIntegrationTest.forgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing` |
| 申請中の申請の一覧を見る | 承認者だけができる。自分の申請は出ない | T-1、T-1b、T-3 | `ApplicationServiceTest.listsPendingExceptOwn`、`ApplicationFlowIntegrationTest.listsPendingApplicationsOfOthers`、`ApplicationRepositoryIT.readsOnlyPendingApplicationsOfOthers`、`ApplicationFlowIntegrationTest.approverEntriesCheckForgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`SecurityErrorHandlersTest.roleRestrictedEntriesReturnE3` |
| 申請の詳細を見る | 申請者は自分の申請、承認者は申請中の他人の申請 | T-1、T-1b、T-3 | `ApplicationFlowIntegrationTest.hiddenAndMissingApplicationsLookTheSame`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationServiceTest.approverSeesPendingApplicationOfOthers`、`ApplicationFlowIntegrationTest.approverSeesDetailOnlyWhilePending`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.readsOnlyPendingApplicationsOfOthers` |
| 承認と却下をする | 承認者だけができる。自分の申請は除く | T-1、T-1b、T-3 | `ApplicationFlowIntegrationTest.approverEntriesCheckForgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`SecurityErrorHandlersTest.roleRestrictedEntriesReturnE3`、`ApplicationServiceTest.refusesInDecidedOrder`、`ApplicationFlowIntegrationTest.refusalsChangeNothing`、`ApplicationFlowIT.refusedDecisionsChangeNothing`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers`、`ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIT.applyDecideAndSeeResult` |

### Spring Security の設定で確かめること

| 対象 | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| 画面のファイル（HTML・CSS・JavaScript） | だれでも読める（`GET` だけ）。挙げていないファイルの名前と、`GET` 以外は拒む。配るときはログインの状態を読まず、書かない。セキュリティヘッダーは付き、Cookie は返さない | T-1、T-3 | `ScreenFileIntegrationTest.everyScreenFileCanBeReadWithoutLogin`、`ScreenFileIntegrationTest.unlistedFilesAreDenied`、`ScreenFileIntegrationTest.otherMethodsOnScreenFilesAreDenied`、`ScreenFileSessionIdResolverTest.getOfScreenFileHasNoSessionId`、`ScreenFileSessionIdResolverTest.otherRequestsAreLeftToCookieResolver`、`ScreenFileSessionIdResolverTest.writingAndExpiringArePassedOn`、`ScreenFileIT.loggedInReadingScreenFilesDoesNotTouchSession` |
| `POST /api/login` | ログインなしで使える | T-1、T-3 | `AuthFlowIntegrationTest.loginMeLogout`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout` |
| `GET /api/csrf-token` | ログインなしで使える | T-1、T-3 | `AuthFlowIntegrationTest.csrfTokenResponseHasTokenAndHeaderName`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout` |
| `POST /api/logout`、`GET /api/me` | ログインした人だけ | T-1、T-3 | `AuthFlowIntegrationTest.forgedCheckComesBeforeLoginCheck`、`LoginFlowIT.unlistedUrlsAreDeniedAndErrorsKeepTheirShape` |
| `POST /api/applications`、`GET /api/applications/mine` | 申請者だけ | T-1、T-3 | `ApplicationFlowIntegrationTest.roleDecidesWhichEntriesCanBeUsed`、`ApplicationFlowIntegrationTest.forgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing` |
| `GET /api/applications/pending` | 承認者だけ | T-1、T-3 | `ApplicationFlowIntegrationTest.approverEntriesCheckForgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`SecurityErrorHandlersTest.roleRestrictedEntriesReturnE3`、`ApplicationFlowIntegrationTest.listsPendingApplicationsOfOthers` |
| `GET /api/applications/{番号}` | 申請者と承認者 | T-1、T-1b、T-3 | `ApplicationFlowIntegrationTest.hiddenAndMissingApplicationsLookTheSame`、`ApplicationFlowIntegrationTest.forgedThenLoginThenRole`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationServiceTest.approverSeesPendingApplicationOfOthers`、`ApplicationFlowIntegrationTest.approverSeesDetailOnlyWhilePending`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.readsOnlyPendingApplicationsOfOthers` |
| `POST /api/applications/{番号}/approve`、`POST /api/applications/{番号}/reject` | 承認者だけ | T-1、T-1b、T-3 | `ApplicationFlowIntegrationTest.approverEntriesCheckForgedThenLoginThenRole`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`SecurityErrorHandlersTest.roleRestrictedEntriesReturnE3`、`ApplicationServiceTest.approvesAndRejectsAsLoggedInUser`、`ApplicationFlowIntegrationTest.approvesAndRejects`、`ApplicationFlowIT.applyDecideAndSeeResult`、`ApplicationRepositoryIT.handlesOnlyPendingApplicationsOfOthers` |
| 上のどれでもない URL | すべて拒む | T-1、T-3 | `AuthFlowIntegrationTest.unlistedUrlsAreDenied`、`LoginFlowIT.unlistedUrlsAreDeniedAndErrorsKeepTheirShape`、`ApplicationFlowIntegrationTest.changeMethodsAreDenied`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`ScreenFileIntegrationTest.unlistedFilesAreDenied`、`ScreenFileIntegrationTest.otherMethodsOnScreenFilesAreDenied` |
| 部品が初めから用意するログインの画面と、ログアウトの URL | 使われないこと | T-1、T-3 | `AuthFlowIntegrationTest.unlistedUrlsAreDenied`、`LoginFlowIT.unlistedUrlsAreDeniedAndErrorsKeepTheirShape` |

### 設計で「テストする」とした項目

| 項目 | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| 内部でのエラーの処理の回し先（`/error`） | E-1〜E-9 と予期しないエラーが、仕様のとおりに返る。外から `/error` を呼んだら拒む | T-1、T-3 | `ErrorPageControllerTest.errorPageKeepsClientStatusWithoutBody`、`ErrorPageControllerTest.errorPageReturnsInquiryNumberForServerError`、`AuthFlowIntegrationTest.unlistedUrlsAreDenied`、`LoginFlowIT.unlistedUrlsAreDeniedAndErrorsKeepTheirShape`、`ApplicationFlowIT.deniedRequestsChangeNothing`、`ApplicationFlowIT.applyListAndDetail`、`ApplicationFlowIT.invalidInputIsNotWritten`、`ApplicationFlowIT.refusedDecisionsChangeNothing`、`ApplicationFlowIT.handleFailureReturnsOnlyInquiryNumber`、`LoginFlowIT.repeatedFailuresLockWithSameResponse`、`LoginFlowIT.oversizedIsRefusedBeforeLoginAndForgeryChecks`、`AuthFlowIntegrationTest.failureResponsesAreTheSame` |
| ログインの状態の作り直し | ログインしたときに作り直し、前の状態と CSRF トークンを引き継がない | T-1、T-3 | `AuthFlowIntegrationTest.loginRecreatesSessionAndToken`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout` |
| ログインの状態の保存の形 | 2種類の決まった形の JSON で保存する。書き換えた値や入れ替えた値は組み立てず、ログインした人の値は E-2、CSRF トークンの値は E-1 になり、もう一度ログインできる。読めなかったことを、値を書かずに記録する。2種類のほかのものは保存しない | T-1、T-3 | `SessionValueConverterTest.loginUserRoundTrip`、`SessionValueConverterTest.csrfTokenRoundTrip`、`SessionValueConverterTest.acceptsBoundaryValues`、`SessionValueConverterTest.rejectsEverythingButTheDecidedShapes`、`SessionValueConverterTest.refusesToWriteOtherValues`、`CheckedCsrfTokenRepositoryTest.otherValueIsTreatedAsMissing`、`CheckedCsrfTokenRepositoryTest.deferredLoadReplacesOtherValue`、`LoginNameIndexResolverTest.resolvesLoginName`、`LoginNameIndexResolverTest.otherValuesHaveNoName`、`OperationLogTest.writesUnreadableSession`、`SessionFormIntegrationTest.storedValuesAreDecidedJson`、`SessionFormIntegrationTest.serializedPartInLoginValueIsNotBuilt`、`SessionFormIntegrationTest.serializedPartInTokenValueIsNotBuilt`、`SessionFormIntegrationTest.rewrittenValuesAreRefusedWithoutLeaking`、`SessionFormIntegrationTest.swappedValuesAreNotAccepted`、`SessionFormIntegrationTest.tokenCanBeFetchedRightAfterSwap`、`SessionFormIntegrationTest.otherValuesAreNotSaved`、`LoginFlowIT.rewrittenStateIsNotBuiltAndCanLoginAgain` |
| 空白だけの内容 | データベースの制約でも拒む（全角の空白を含む）。アプリの確かめと同じ結果になる | T-1b、T-3 | `ApplicationSchemaIT.blankRangeMatchesApplication`、`ApplicationFlowIT.invalidInputIsNotWritten` |
| 本文の大きさを確かめたあとの扱い | 大きさを知らせない本文の読み取りに失敗したら 400、本文なし、記録なし。後ろの処理の例外はそのまま届く。読んだ本文は、後ろの処理が今までどおり読める | T-1、T-3 | `RequestSizeLimitFilterTest.readFailureIsBadRequestWithoutBodyOrLog`、`RequestSizeLimitFilterTest.exceptionsFromLaterProcessingAreNotCaught`、`CachedBodyRequestTest.formPostKeepsParameters`、`CachedBodyRequestTest.brokenOrTooManyFormParametersThrow`、`LoginFlowIT.responsesAreTheSameWithAndWithoutLength`、`CachedBodyRequestTest.otherRequestsDoNotReadParametersFromBody` |
| ファイルの受け取り（multipart） | ファイルとして受け取らない。ログインと申請は 415、CSRF トークンがなければ E-1、承認と却下は本文を無視する。形が崩れていても 500 にならない | T-1、T-3 | `LoginFlowIT.multipartIsNotAccepted`、`ApplicationFlowIT.decisionIgnoresAnyBody`、`ApplicationFlowIntegrationTest.otherContentTypeIsUnsupported` |

### 画面ごとの表示の決まり

画面のプログラムの動きは、CI で流す単体のテスト（T-1）で確かめる。公開の前の確認では、画面の自動テスト（T-4）を流して確かめ、責任者も画面で触って確かめる（T-5）。画面が変わる載せ直しの前にも、画面の自動テストを流して確かめる（「載せ直しの確認」）。

単体のテストの名前は、`ファイルの名前「テストの名前」` の形で書く。右の列は、単体のテストが応答を偽物にし、ブラウザーを使わないために確かめられず、画面の自動テストだけで見る分である。段に T-4 がない行は、単体のテストで確かめる。右の列が「なし」の行も含め、単体のテストで確かめる行も、公開の前と、画面が変わる載せ直しの前に画面の自動テストを流すことは変わらない。

| 画面 | 確かめること | 段 | テストの名前 | 画面の自動テストだけで見る分 |
|---|---|---|---|---|
| S-1 | ログインできなかったときは、どの理由でも同じ表示 | T-1、T-4、T-5 | `login.test.js「S-1: ログインできなかったときは、理由にかかわらず同じ文を出す」`、`ErrorScreenIT.loginShowsFailures` | 本物のサーバーが、どの理由でも同じ応答を返し、画面の表示が同じになること |
| S-2 | 自分の申請だけを表示する。申請中の申請には、扱った承認者と日時がない。取り消しと直しの操作がない。承認者の役割も持つ人は S-4 に移れる | T-1、T-4、T-5 | `my-applications.test.js「S-2: 番号の数の小さい順に並べ、番号、金額、内容、申請した日時、状態、扱った承認者と日時を出す」`、`my-applications.test.js「S-2: 申請がなければ、表を出さずに、ないことを出す」`、`my-applications.test.js「S-2: 取り消しと直しの操作はなく、本文から申請の画面に移れる」`、`common.test.js「S-2〜S-5: 上部は、表示の名前と役割、ホーム、役割で使える一覧、ログアウトの順に出る」`、`ContentScreenIT.listsAndDetailShowDecidedItems`、`ContentScreenIT.movesAlongEveryArrow`、`ContentScreenIT.narrowScreenKeepsTable`、`ContentScreenIT.bothRolesHeaderLinksOnEveryScreen` | サーバーが自分の申請だけを返すこと。リンクを押して移ること。幅の狭い画面の表 |
| S-3 | 入力が正しくないときに表示が出る | T-1、T-4、T-5 | `new-application.test.js「S-3: 入力が正しくない欄の近くに文を出し、打ち込んだ値を残して、次の送信で消す」`、`new-application.test.js「S-3: 数にできない金額は送らず、欄の近くに知らせて、欄を選ぶ」`、`new-application.test.js「S-3: 前後の空白を除いた半角の数字は、範囲にかかわらず数にして送る」`、`new-application.test.js「S-3: 内容は、打ち込んだまま送る(空、空白だけ、200文字を超えるものも、判定はサーバー)」`、`InputScreenIT.outOfRangeIsJudgedByServer`、`InputScreenIT.contentBoundaries` | 本物のサーバーが範囲の外の金額と内容を断り、内容の200文字を受け付けることと、画面の表示が合うこと |
| S-4 | 自分の申請を表示しない。扱った申請は一覧から消える。申請者の役割も持つ人は S-2 に移れる | T-1、T-4、T-5 | `pending.test.js「S-4: 番号の数の小さい順に並べ、番号、申請者、金額、内容、申請した日時を出す」`、`pending.test.js「S-4: 申請がなければ、表を出さずに、ないことを出す」`、`common.test.js「S-2〜S-5: 上部は、表示の名前と役割、ホーム、役割で使える一覧、ログアウトの順に出る」`、`ContentScreenIT.listsAndDetailShowDecidedItems`、`FlowScreenIT.applyLogoutDecideAndSeeResult`、`ContentScreenIT.movesAlongEveryArrow`、`ContentScreenIT.bothRolesHeaderLinksOnEveryScreen` | サーバーが自分の申請と扱った申請を返さないこと。リンクを押して移ること |
| S-5 | 見える申請だけを表示し、ほかは「ない」と表示する。自分の申請には承認と却下の操作を出さない。取り消しと直しの操作がない | T-1、T-4、T-5 | `detail.test.js「S-5: 承認者が他人の申請を開くと、中身と、承認と却下の操作と、申請中の一覧への戻りを出す」`、`detail.test.js「S-5: 自分の申請かは一覧の番号で見分け、承認と却下を出さず、扱った承認者と日時と自分の一覧への戻りを出す」`、`detail.test.js「S-5: 自分の一覧にない申請でも、承認者の役割がないか、申請中でなければ、承認と却下を出さない」`、`detail.test.js「S-5: 番号の指定がないか数字だけでないときは、詳細と自分の一覧を呼ばずに「ない」を出す」`、`detail.test.js「S-5: 申請がないか見る権限がない(E-4)ときは「ない」を出し、戻り先は役割で決まる」`、`detail.test.js「S-5: 開いている間に扱われて E-4 になったら、中身と操作を消して「ない」を出し、上部は残す」`、`detail.test.js「S-5: 承認と却下の前に、申請の中身を出して「やめる」が選ばれた確かめの表示を挟み、やめると送らない」`、`detail.test.js「S-5: 承認と却下は、CSRF トークンを付けて送り、成功したら印を残して申請中の一覧に移る」`、`AccessScreenIT.ownApplicationHasNoActions`、`AccessScreenIT.hiddenMissingAndUnreadableLookSame`、`ContentScreenIT.confirmationShowsContentAndCancelSendsNothing`、`ErrorScreenIT.handledWhileOpenBecomesNotFound` | サーバーが見えない申請を返さないこと。確かめの表示を Escape キーで閉じること。「戻る」のリンクを押して移ること |
| S-2、S-4、S-5 | 申請の内容に `<script>alert(1)</script>` などの、画面の部品に見える文字を入れて申請し、どの画面でも文字のまま表示される（画面の部品として扱われず、プログラムも動かない） | T-1、T-4、T-5 | `my-applications.test.js「S-2: 内容と承認者の名前は、画面の部品にせず、文字のまま出す」`、`pending.test.js「S-4: 申請者の名前と内容は、画面の部品にせず、文字のまま出す」`、`detail.test.js「S-5: 申請者の名前と内容は、詳細でも確かめの表示でも、文字のまま出す」`、`common.test.js「S-2〜S-5: 表示の名前に画面の部品に見える文字があっても、文字のまま出す」`、`SafetyScreenIT.contentIsShownAsText`、`SafetyScreenIT.displayNameIsShownAsText` | 本物のブラウザーでプログラムが動かないこと。申請してから表示までを通すこと |
| S-2〜S-5 | 上部のリンクが、どの画面でも、役割が足りない表示と「ない」の表示でも、同じ並び（ホーム、役割で使える一覧、ログアウト）になる。「ホーム」で役割のホームに、一覧のリンクでその一覧に移れる（両方の役割を持つ人は、S-3 から S-4 に、S-5 から S-2 と S-4 に移れる） | T-1、T-4、T-5 | `common.test.js「S-2〜S-5: 上部は、表示の名前と役割、ホーム、役割で使える一覧、ログアウトの順に出る」`、`common.test.js「S-2〜S-4: 役割が足りないときは、一覧の応答を待たずに、使えない表示と使える画面へのリンクを出す」`、`detail.test.js「S-5: 申請がないか見る権限がない(E-4)ときは「ない」を出し、戻り先は役割で決まる」`、`ContentScreenIT.bothRolesHeaderLinksOnEveryScreen`、`ContentScreenIT.movesAlongEveryArrow`、`FlowScreenIT.headerLeadsHomeAfterDecision` | リンクを押して実際に移ること |
| S-2、S-4 | 申請と、承認と却下のあとに着く画面でも、上部のリンクが同じ並びで、「ホーム」でホームに移れる | T-1、T-4、T-5 | `common.test.js「S-2〜S-5: 操作の結果の印は、API を呼ぶ前に読んで消し、読み込めたら1回だけ出す」`、`FlowScreenIT.headerLeadsHomeAfterDecision`、`ContentScreenIT.bothRolesHeaderLinksOnEveryScreen`、`FlowScreenIT.applyLogoutDecideAndSeeResult` | 申請や承認のあとに実際にその画面に着くことと、承認のあとの画面で「ホーム」を押して移ること |
| S-2〜S-5 | 送信に失敗した表示（申請、承認、却下、ログアウト）と、開いている間に「ない」に変わった表示でも、上部のリンクが残る。読み込みに失敗した表示では、上部のリンクを出さない | T-1、T-4 | `common.test.js「S-2〜S-5: ログアウトに失敗したら画面に残り、上部はそのままで、もう一度押せる」`、`common.test.js「S-2〜S-5: 送信の E-1 は、API-3 で確かめて CSRF トークンを受け取り直し、自動では送り直さない」`、`new-application.test.js「S-3: 送信できなかったときは決まった文を出し、通信の失敗と読めない応答では一覧で確かめるように添える」`、`detail.test.js「S-5: 承認と却下を送れなかったときは決まった文を出し、画面に残って、もう一度押せる」`、`detail.test.js「S-5: 開いている間に扱われて E-4 になったら、中身と操作を消して「ない」を出し、上部は残す」`、`common.test.js「S-2〜S-5: 開いたときの読み込みに失敗したら、読み込みの失敗の文だけを出す」`、`ErrorScreenIT.forgedSendAsksToOperateAgain`、`ErrorScreenIT.handledWhileOpenBecomesNotFound` | なし |
| S-1〜S-5 | ログインから申請、承認と却下、結果の確認までが通り、画面の表示がデータベースの中身と合う。移り先は役割で決まり、ログイン済みの人もログインし直せる | T-1、T-4、T-5 | `login.test.js「S-1: 成功したら、役割のホームに移り、打ち込んだパスワードと印を残さない」`、`login.test.js「S-1: 開いたときは、CSRF トークンを受け取ってから欄を出し、自分の情報は確かめない」`、`FlowScreenIT.applyLogoutDecideAndSeeResult`、`ContentScreenIT.loggedInPersonCanLoginAgain` | ログインから結果の確認までを通すことと、画面の表示がデータベースの中身と合うこと。ログイン済みの人が、本物のサーバーでログインし直せること |
| S-2〜S-5 | ログインしていないときと状態が消えたときは S-1 に移る。役割が足りない画面は使えない。ログアウトのあとに「戻る」で中身が出ない | T-1、T-4、T-5 | `common.test.js「S-2〜S-5: ログインしていないときは、S-1 に移り、中身を出さない」`、`common.test.js「S-2〜S-5: 送信の E-1 のあと、ログインの状態が消えていれば S-1 に移る」`、`new-application.test.js「S-3: ログインしていない(E-2)という応答では、S-1 に移る」`、`detail.test.js「S-5: 承認と却下の E-2 は S-1 に移り、E-1 は CSRF トークンを受け取り直して送り直しを促す」`、`common.test.js「S-2〜S-4: 役割が足りないときは、一覧の応答を待たずに、使えない表示と使える画面へのリンクを出す」`、`common.test.js「S-1〜S-5: 「戻る」で画面が復元されたら、中身を隠して読み込み直す」`、`AccessScreenIT.anonymousMovesToLogin`、`AccessScreenIT.expiredSessionMovesToLogin`、`AccessScreenIT.screenWithoutRoleShowsOnlyLinks`、`AccessScreenIT.backAfterLogoutShowsNothing` | ログインの状態が実際に消えること。ログアウトのあとに本物のブラウザーの「戻る」で中身が出ないこと |
| S-1〜S-5 | エラー、通信の失敗、読み込みの失敗が決まったとおりに表示され、続けて押しても要求が1回になる | T-1、T-4 | `common.test.js「S-2〜S-5: 開いたときの読み込みに失敗したら、読み込みの失敗の文だけを出す」`、`login.test.js「S-1: CSRF トークンを受け取れなければ、読み込みの失敗の文だけを出す」`、`login.test.js「S-1: E-1 は、自分の情報を確かめずに CSRF トークンを受け取り直し、自動では送り直さない」`、`login.test.js「S-1: サーバーのエラー、通信の失敗、読めない応答は、決まった文を出して画面に残る」`、`common.test.js「S-2〜S-5: 送信の E-1 は、API-3 で確かめて CSRF トークンを受け取り直し、自動では送り直さない」`、`new-application.test.js「S-3: 送信できなかったときは決まった文を出し、通信の失敗と読めない応答では一覧で確かめるように添える」`、`detail.test.js「S-5: 承認と却下を送れなかったときは決まった文を出し、画面に残って、もう一度押せる」`、`detail.test.js「S-5: E-5 と E-6 は、サーバーの文を出して、承認と却下の操作を消す」`、`common.test.js「S-2〜S-5: ログアウトに失敗したら画面に残り、上部はそのままで、もう一度押せる」`、`login.test.js「S-1: 続けて押しても、要求は1回」`、`new-application.test.js「S-3: 続けて押しても、要求は1回」`、`detail.test.js「S-5: 送っている間は承認も却下も押せず、続けて決めても要求は1回」`、`common.test.js「S-2〜S-5: ログアウトを続けて押しても、要求は1回」`、`ErrorScreenIT.forgedLoginFetchesTokenAgain`、`ErrorScreenIT.forgedSendAsksToOperateAgain`、`ErrorScreenIT.secondPressSendsNothing` | 本物のブラウザーで二度押し（ダブルクリック）をしたときの動き |
| S-1、S-3 | 大きすぎる入力を送ると、短くするように案内する文が出て、打ち込んだ値が残り、ボタンが押せる | T-1、T-4 | `login.test.js「S-1: 大きすぎる入力(E-9)は、短くするように案内し、打ち込んだ値を残す」`、`new-application.test.js「S-3: 送信できなかったときは決まった文を出し、通信の失敗と読めない応答では一覧で確かめるように添える」`、`ErrorScreenIT.oversizedInputShowsSentenceAndKeepsValues` | 本物のサーバーが上限を超える入力に返す応答 |
| S-1〜S-5 | CSRF トークンと入力の値が URL と保存場所に残らない。結果の表示は1回だけ。プログラムが動かないときは送れない。`/favicon.ico` を求めず、読み込みの指定の違反が出ない | T-1、T-4 | `common.test.js「S-2〜S-5: CSRF トークンは読む要求に付けず、URL にも保存場所にも置かない」`、`new-application.test.js「S-3: 打ち込んだ値を、URL と保存場所に置かない」`、`login.test.js「S-1: 成功したら、役割のホームに移り、打ち込んだパスワードと印を残さない」`、`common.test.js「S-2〜S-5: 操作の結果の印は、API を呼ぶ前に読んで消し、読み込めたら1回だけ出す」`、`common.test.js「S-2〜S-5: 決まった形でない印は、結果の文を出さずに消す」`、`common.test.js「S-2〜S-5: 読み込みに失敗しても、ログインの画面に移っても、印は残らない」`、`common.test.js「S-2〜S-5: 保存場所が使えないときも、画面が開き、ログアウトで移れる」`、`new-application.test.js「S-3: 保存場所に書けないときも、結果を出さないだけで一覧に移る」`、`common.test.js「S-1〜S-5: 入力の欄と送信のボタンは、画面のプログラムが動き出すまで出ない」`、`SafetyScreenIT.secretsStayOutOfUrlAndStorage`、`SafetyScreenIT.flashIsShownOnceAndRemoved`、`SafetyScreenIT.nothingCanBeSentWithoutScript`、`SafetyScreenIT.faviconIcoIsNotRequested` | `/favicon.ico` を求めないことと、読み込みの指定の違反が出ないこと。プログラムを止めたブラウザーでの表示 |
| S-2〜S-5 | CSRF トークン、自分の情報、一覧や詳細が、互いの応答を待たずに送られる。S-5 の自分の一覧は、申請者の役割があると分かってから送られ、承認者だけの人では送られない | T-1 | `common.test.js「S-2〜S-5: 開いたときは、CSRF トークン、自分の情報、一覧や詳細を、互いの応答を待たずに送る」`、`detail.test.js「S-5: 申請者の役割がある人は、役割が分かってから自分の一覧を呼び、CSRF トークンと詳細の応答は待たない」`、`detail.test.js「S-5: 承認者だけの人には、自分の一覧を呼ばない」` | なし |
| S-2〜S-5 | CSRF トークン、自分の情報、役割、一覧や詳細の順に確かめる。失敗と決まったら残りの応答を待たない。「ない」は自分の一覧の結果を見てから出す | T-1 | `common.test.js「S-2〜S-5: CSRF トークン、自分の情報、一覧や詳細の順に確かめる」`、`common.test.js「S-2〜S-5: 失敗と決まったら残りの応答を待たず、あとで失敗しても受け取り手のない失敗にしない」`、`common.test.js「S-2〜S-4: 役割が足りないときは、一覧の応答を待たずに、使えない表示と使える画面へのリンクを出す」`、`detail.test.js「S-5: 詳細と自分の一覧の失敗は、詳細を先に扱う」`、`detail.test.js「S-5: 申請者の役割がある人は、「ない」を出す前に自分の一覧の結果を見る」` | なし |
| S-2、S-4、S-5 | 申請した日時を日本時間で表示し、残っていない申請は「記録なし」と表示する。残っていない申請も承認と却下ができる。項目がないか日時として読めない応答は、読み込みの失敗にする。承認と却下の前の確かめの表示には、申請した日時を出さない | T-1、T-4、T-5 | `detail.test.js「S-5: 申請者の名前と内容は、詳細でも確かめの表示でも、文字のまま出す」`、`ContentScreenIT.confirmationShowsContentAndCancelSendsNothing`、`my-applications.test.js「S-2: 番号の数の小さい順に並べ、番号、金額、内容、申請した日時、状態、扱った承認者と日時を出す」`、`pending.test.js「S-4: 番号の数の小さい順に並べ、番号、申請者、金額、内容、申請した日時を出す」`、`detail.test.js「S-5: 申請した日時が残っていない申請は「記録なし」と出し、承認も却下もできる」`、`common.test.js「S-2、S-4、S-5: 申請した日時の項目がないか、日時として読めない応答は、読み込みの失敗にする」`、`ContentScreenIT.listsAndDetailShowDecidedItems`、`FlowScreenIT.applyLogoutDecideAndSeeResult`、`FlowScreenIT.applicationWithoutAppliedAtCanBeDecided` | 本物のサーバーが返す日時が3つの画面に出ること。残っていない申請を実際に承認と却下すること |
| 画面のファイル | 使わないと決めた書き方がない。`form` はすべて `method="post"`。画面のしるしにプログラムがない | T-1 | `ScreenFileSourceTest.forbiddenWritingsAreNotUsed`、`ScreenFileSourceTest.htmlKeepsDecidedShape`、`ScreenFileSourceTest.faviconHasNoProgram` | なし（Java の単体のテストで確かめる） |

画面の移り方（ログインの状態がないときは S-1 に移る、役割が足りない画面は使えない、など）も、あわせて画面で触って確かめる。

### パスワードの照合と、利用する人の登録

| 項目 | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| 照合の部品 | Argon2id の部品だけで照合する。方式を見分けて照合する仕組み（`DelegatingPasswordEncoder`）は使わない | T-1 | `PasswordHashingTest.applicationEncoderIsLimitedArgon2Only`、`PasswordHashingTest.hashUsesDecidedSettings` |
| 一覧が読めない | 起動を止める | T-1 | `UserRegistrationServiceTest.unreadableListStops`、`StartupIntegrationTest.unreadableListStopsStartupWithoutLoggingContent` |
| 項目の欠け | 起動を止める | T-1 | `UserRegistrationServiceTest.missingBlankOrNonTextItemsStop`、`UserRegistrationServiceTest.loginNameLengthAndSurroundingSpaces`、`UserRegistrationServiceTest.emailLengthBoundary`、`UserRegistrationServiceTest.brokenEmailStops`、`UserRegistrationServiceTest.emailWithLineOrParagraphSeparatorStops`、`UserRegistrationServiceTest.displayNameWithSurroundingSpacesStops` |
| 使ってよい文字の外の文字がある | 起動を止める | T-1 | `UserRegistrationServiceTest.loginNameAllowsOnlyDecidedCharacters`、`UserRegistrationServiceTest.emailAllowsOnlyVisibleAsciiCharacters`、`UserRegistrationServiceTest.displayNameAllowsDecidedCharacters`、`UserRegistrationServiceTest.displayNameRejectsOtherCharacters` |
| ハッシュにする道具に、対になっていないサロゲートを含むパスワードを入れる | ハッシュを出さず、理由を出して終了の番号 1 で断る | T-1 | `PasswordHashToolTest.refusesUnpairedSurrogateFromConsole`、`PasswordHashToolTest.refusesBytesThatAreNotUtf8` |
| ログインの名前の重なり | 起動を止める | T-1 | `UserRegistrationServiceTest.duplicateLoginNameStops` |
| 役割がない | 起動を止める | T-1 | `UserRegistrationServiceTest.badRolesStop` |
| `{noop}` の印の付いた値 | 起動を止める | T-1 | `UserRegistrationServiceTest.wrongHashStops`、`StartupIntegrationTest.brokenItemStopsStartupWithoutLoggingContent` |
| 別の方式のハッシュ | 起動を止める | T-1 | `UserRegistrationServiceTest.wrongHashStops` |
| 設定の値が m=19456、t=2、p=1 と違う | 起動を止める | T-1 | `UserRegistrationServiceTest.wrongHashStops` |
| 正しい一覧の登録 | データベースに入る。同じログインの名前がすでにあれば、入れず、書き換えない。2つの台が同時に起動しても重ならない。途中でデータベースの失敗が起きたら、その回の登録をすべて取り消して、起動を止める（同じログインの名前がすでにあって入れないことは、失敗に数えない）。ジョブは登録しない | T-1、T-1b、T-3 | `UserRegistrationServiceTest.registersValidList`、`StartupIntegrationTest.registersAndDoesNotOverwrite`、`UserRepositoryIT.doesNotOverwriteExistingName`、`LoginFlowIT.startupRegisteredUserCanLoginAndLogout`、`LoginFlowIT.registrationByTwoInstancesAtOnceDoesNotDuplicate`、`LoginFlowIT.registrationFailureMidwayRegistersNobody`、`JobStartupIntegrationTest.runsOnceWithoutServer`、`JobWithoutUserListIntegrationTest.startsAndFinishes` |

### 知らせと知らせ直し

| 流れの段 | 確かめること | 段 | テストの名前 |
|---|---|---|---|
| 承認・却下のときの流れ 1（まとめて確定する） | 申請の更新と知らせの記録は、片方が失敗したら両方を戻す | T-1、T-3 | `NotificationFlowIT.recordFailureRollsBackDecision`、`NotificationFlowIT.concurrentDecisionsMakeOneNotification`、`ApplicationServiceTest.notificationRecordFailureStopsBeforeSending`、`ApplicationServiceTest.zeroUpdatedRowsMakesNoNotification`、`ApplicationFlowIT.handleFailureReturnsOnlyInquiryNumber` |
| 承認・却下のときの流れ 2（その場で1回送る） | 確定したあと、トランザクションの外で送る | T-1、T-3 | `ApplicationServiceTest.recordsNotificationThenSendsAfterDecision`、`NotificationFlowIntegrationTest.approveAndRejectSendOneNotificationEach`、`NotificationFlowIT.approveAndRejectSendNotification` |
| 承認・却下のときの流れ 3（ほかの未送信の知らせも送る） | 次に送る時刻が今以前の（ちょうどの時刻も含む）ほかの未送信の知らせを、古いものから5件まで送る | T-1、T-1b | `NotificationServiceTest.sendsNewOneFirstThenOthers`、`NotificationFlowIntegrationTest.sendsUpToFiveOldestDueWithNewOne`、`NotificationRepositoryIT.readsDueInOrder`、`NotificationRepositoryIT.otherUnsentNotificationsKeepEachApplicantAndContent` |
| 承認・却下のときの流れ 4（応答を返す） | 送ることや、送った結果の記録が失敗しても、応答は 200 のまま | T-1、T-3 | `NotificationFlowIntegrationTest.sendFailureStillSucceeds`、`NotificationFlowIntegrationTest.recordingFailureStillSucceeds`、`NotificationFlowIT.failsOnceThenSentByJob` |
| ジョブの流れ 1（起こされる） | Cloud Scheduler が、ジョブを起こせる | T-5 | |
| ジョブの流れ 2（送る） | 次に送る時刻が今以前の（ちょうどの時刻も含む）未送信の知らせを、古いものからすべて、1回の実行で1回だけ送る | T-1、T-1b、T-3 | `NotificationServiceTest.jobSendsEveryDueOnceAndContinuesAfterFailure`、`JobStartupIntegrationTest.runsOnceWithoutServer`、`NotificationRepositoryIT.readsDueInOrder`、`NotificationRepositoryIT.jobNotificationsKeepEachApplicantAndContent`、`NotificationFlowIT.failsOnceThenSentByJob` |
| ジョブの流れ 3（次に進む） | 1件送れなくても、次の知らせに進む | T-1 | `NotificationServiceTest.jobSendsEveryDueOnceAndContinuesAfterFailure` |
| ジョブの流れ 4（片付ける） | 期限が切れたログインの状態を消して、終わる | T-1、T-1b | `JobServiceTest.sendsThenDeletesExpiredSessions`、`JobServiceTest.failureIsRecordedAndSanitized`、`NotificationJobRunnerTest.callsJobAndPropagatesFailure`、`JobStartupIntegrationTest.runsOnceWithoutServer`、`NotificationRepositoryIT.deletesExpiredSessionsWithAttributes` |
| 送った結果の記録（送る前） | 送る前に印を付けない | T-1 | `NotificationServiceTest.writesNothingBeforeSending` |
| 送った結果の記録（送れた） | 未送信の知らせにだけ書く。回数を1増やし、送信済みにし、次に送る時刻を空にする | T-1、T-1b | `NotificationFlowIntegrationTest.approveAndRejectSendOneNotificationEach`、`NotificationRepositoryIT.writesResults` |
| 送った結果の記録（送れなかった） | 回数を1増やし、7回で「送れない」にする。7回より少なければ、次に送る時刻を決め直す。数の上限で拒まれた場合も同じ | T-1、T-1b | `NotificationServiceTest.failureWritesNextTimeAndRecordsGivingUp`、`ResendMailSenderTest.refusalKeepsOnlyStatusAndName`、`ResendMailSenderTest.transportFailureBecomesResult`、`ResendMailSenderTest.callOverTenSecondsIsNotSent`、`NotificationFlowIntegrationTest.retriesEveryTenMinutesUntilSeventhFailure`、`NotificationRepositoryIT.writesResults`、`MailDisabledIntegrationTest.disabledSenderCountsAsNotSent` |
| 送った結果の記録（上書きしない） | 回数は書き換えの中で1増やす。送信済みの知らせを、送れなかった結果で上書きしない。送れたという結果は未送信の知らせにだけ書き、「送れない」か送信済みの知らせを書き換えない | T-1、T-1b | `NotificationServiceTest.failureOnSettledNotificationDoesNotRecordGivingUp`、`NotificationRepositoryIT.writesResults`、`NotificationRepositoryIT.concurrentFailuresAreBothCounted` |
| 次に送る時刻 | 送ろうとした時刻より後の、最初の10分の区切りにする | T-1 | `NotificationServiceTest.nextSendAtIsFirstBoundaryStrictlyAfter`、`NotificationServiceTest.recordsWithNextBoundary` |
| 知らせの中身 | 申請の番号、申請者の表示の名前と番号、金額、内容（改行などを空白にして1行）、結果、扱った承認者の表示の名前と番号、扱った日時を書く。宛先は設定の決めた1件だけで、利用する人のメールアドレスは使わない。文字だけの形式 | T-1、T-1b、T-3、T-5 | `NotificationServiceTest.buildsMailText`、`NotificationServiceTest.contentIsWrittenOnOneLine`、`NotificationServiceTest.onlyControlCharactersAndSeparatorsAreReplaced`、`ResendMailSenderTest.passesValuesAsPlainText`、`ResendMailSenderTest.everyMailGoesOnlyToTheGivenAddress`、`NotificationFlowIntegrationTest.approveAndRejectSendOneNotificationEach`、`NotificationFlowIntegrationTest.contentBreaksBecomeSpacesOnlyInMail`、`MailSwitchIntegrationTest.everyNotificationGoesOnlyToConfiguredAddress`、`NotificationRepositoryIT.otherUnsentNotificationsKeepEachApplicantAndContent`、`NotificationRepositoryIT.jobNotificationsKeepEachApplicantAndContent`、`NotificationFlowIT.approveAndRejectSendNotification` |
| 知らせの記録 | 送れた、送れなかった、送れないにした、の行に、申請者の番号、扱った承認者の番号、結果、扱った日時（日本時間）を書く。表示の名前、メールアドレス、金額、申請の内容は書かない | T-1、T-1b、T-3 | `OperationLogTest.writesNotificationOperations`、`NotificationServiceTest.logsEachNotificationWithItsOwnApplicantAndApprover`、`NotificationFlowIntegrationTest.logsResultsWithoutAddressOrContent`、`NotificationFlowIT.approveAndRejectSendNotification` |
| メール送信の設定 | 本物の送信を有効にしたのに、鍵か宛先がないか、宛先の形が違えば、起動を止める（サービスもジョブも）。記録に値は出ない。有効にしないときは、鍵と宛先がなくても起動する | T-1、T-1b | `MailConfigTest.trueWithoutKeyFails`、`MailConfigTest.startupStopsWhenEnabledWithBlankKey`、`MailConfigTest.trueWithoutSingleAddressFails`、`MailConfigTest.singleAddressAtTheBoundaryIsAccepted`、`MailConfigTest.startupStopsWithoutSingleAddressAndDoesNotLogTheValue`、`MailConfigTest.disabledNeedsNoDestination`、`JobStartupIntegrationTest.jobDoesNotStartWithoutSingleDestination`、`MailDisabledIntegrationTest.disabledSenderCountsAsNotSent` |
