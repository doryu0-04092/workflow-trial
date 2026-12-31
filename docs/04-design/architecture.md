# システム構成図: 経費の申請と承認

言葉の意味は、[用語集](../glossary.md)にまとめる。
この資料は、[要件定義書](../02-system-requirements/system-requirements.md)と仕様の資料を受けて、どの部品をどこに置き、どうつなぐかを決める。中の処理の進め方は、[処理の設計書](processing.md)にまとめる。データの表は、[テーブル定義書](tables.md)にまとめる。

## 構成図

```mermaid
flowchart TB
    Browser["利用する人のブラウザー"]

    subgraph GCP["Google Cloud（地域はシンガポール）"]
        Service["Cloud Run のサービス（画面と API）<br>だれでも呼べる、台の数の上限は1台<br>アプリ用のアカウントで動く"]
        Scheduler["Cloud Scheduler（1日1回、日本時間の午前4時）<br>Scheduler 用のアカウントで起こす"]
        Job["Cloud Run のジョブ（知らせ直しと片付け）<br>アプリ用のアカウントで動く"]
        Registry["Artifact Registry（コンテナのイメージの置き場所）"]
        Secret["Secret Manager（秘密の置き場所）"]
        Logging["Cloud Logging（記録をためる）"]
    end

    Neon[("Neon（地域はシンガポール）<br>PostgreSQL 18、無料プラン<br>インターネットから届く場所にある")]
    Resend["Resend（メール送信のサービス）"]

    Browser -->|"HTTPS"| Service
    Scheduler -->|"ジョブを起こす"| Job
    Registry -->|"コンテナのイメージ"| Service
    Registry -->|"コンテナのイメージ"| Job
    Service -->|"直接の接続先へ、暗号化した接続"| Neon
    Job -->|"直接の接続先へ、暗号化した接続"| Neon
    Secret -->|"環境変数（版を固定）"| Service
    Secret -->|"環境変数（版を固定）"| Job
    Service -->|"HTTPS の API"| Resend
    Job -->|"HTTPS の API"| Resend
    Service -->|"標準出力の記録"| Logging
    Job -->|"標準出力の記録"| Logging
```

## 部品

| 部品 | すること |
|---|---|
| Cloud Run のサービス | 画面（HTML・CSS・JavaScript）と API を、サービス1つで配る。だれでも呼べる設定にする。システムを使えるのがログインした人だけであることは、アプリが確かめる。 |
| Cloud Run のジョブ | 知らせ直しと、期限が切れたログインの状態の片付けだけをして終わる。 |
| Cloud Scheduler | 1日1回、日本時間の午前4時に、ジョブを起こす（下の「ジョブの起こし方とやり直し」）。 |
| Neon | データベース（PostgreSQL を借りられる、Google Cloud の外のサービス）。PostgreSQL 18、無料プラン。[決定の記録 0006](../adr/0006-database.md) に、選んだ理由を書く。 |
| Artifact Registry | コンテナのイメージの置き場所。 |
| Secret Manager | 秘密を預かる。 |
| Resend | 知らせのメールを送る。[決定の記録 0002](../adr/0002-mail-service.md) に、選んだ理由を書く。 |
| Cloud Logging | アプリの記録をためる。 |

## コンテナのイメージ

アプリを動かすのに要るものをひとまとめにしたもの（コンテナのイメージ）は、1つだけ作る。サービスとジョブは同じイメージを使い、起動の指定だけを変える（ジョブは、環境変数 `SPRING_PROFILES_ACTIVE=job` を渡す。[処理の設計書](processing.md)の「ジョブの起動と終了の番号」）。ただし、載せ直しの間と、サービスだけを前の版に戻している間は、サービスとジョブのイメージが違ってよい（下の「載せ直し」）。[ジョブを作る手引き](https://docs.cloud.google.com/run/docs/create-jobs)のとおり、ジョブはコンテナのイメージを指定して作る。[コンテナの決まり](https://docs.cloud.google.com/run/docs/container-contract)には、ジョブについて "the container must exit with exit code 0 when the job has successfully completed, and exit with a non-zero exit code when the job has failed."、"the container shouldn't listen on a port or start a web server." とある。

作り方は、リポジトリの `Dockerfile` と `.dockerignore` に置く。決まりは次のとおりである。形は、[Spring Boot の手引き](https://docs.spring.io/spring-boot/reference/packaging/container-images/dockerfiles.html)に沿う。

- 組み立てる段（JDK）と動かす段（JRE）を分ける。元のイメージは `eclipse-temurin` で、どちらもダイジェスト（中身の番号）で固定する。ほかの外のイメージや、`ADD` や `curl` での直接の取得は使わない。
- Java の版は、CI（GitHub の上で自動でテストを動かす仕組み）と同じ版にそろえる。上げるときは、CI と一緒に直す。
- 組み立ては Maven Wrapper で行い、取りに行ったものの照合は外さない。組み立てる段には、照合に要る `unzip` だけを足す。テストはここでは動かさない（CI で動かす）。
- 動かす段は、展開した jar の中身だけを持ち、管理者でない利用者で `java` を直接起こす（終了の番号と停止の合図が、そのまま届くようにするため）。
- メモリーは、環境変数 `JAVA_TOOL_OPTIONS` の `-XX:MaxRAMPercentage=50` で指定する（根拠なし。試運転の値）。起動する側で差し替えられる。
- 秘密、接続先、起動の指定（`SPRING_PROFILES_ACTIVE`）は、イメージに入れない。起動する側が渡す。
- 組み立てに読ませるファイルは、`.dockerignore` で、要るものを挙げる形にする。組み立てる前に、読ませるファイルに、Git に入っていないものと、コミットしていない変更がないことを確かめる。

CI では、イメージが組み立てられることを確かめる（[テスト計画書](../05-test-plan/test-plan.md)の W-5）。

## 地域

Cloud Run のサービスとジョブ、Cloud Scheduler、Artifact Registry は、シンガポール（`asia-southeast1`）に置く。データベース（Neon）も、Neon のシンガポールの地域に置く。サービスとジョブをデータベースと同じ地域に置き、行き来の時間を短くするためである。

- Neon の地域の一覧（[Neon の地域](https://neon.com/docs/introduction/regions)）に、"AWS Asia Pacific (Singapore): aws-ap-southeast-1" がある。
- Cloud Scheduler は、`asia-southeast1` で使える（[Cloud Scheduler の使える地域](https://docs.cloud.google.com/scheduler/docs/locations)）。[ジョブを決まった時刻に起こす手引き](https://docs.cloud.google.com/run/docs/execute/jobs-on-schedule)には、Scheduler の地域について "It does not need to match the region used for the Cloud Run job." とあるが、そろえて置く。
- データベースは PostgreSQL 18 にする。テストで使う版（[決定の記録 0005](../adr/0005-test-database.md)）と同じである。[Neon の版の方針](https://neon.com/docs/postgresql/postgres-version-policy)には、"Neon currently supports Postgres 14, 15, 16, 17, 18, and 19." とある。

## サービスの台の数の上限

Cloud Run のサービスの台の数の上限は、1台にする（根拠なし。試運転の値）。ログインを大量に送られたときに、パスワードの照合で使うメモリーが、台の数だけ増えないようにするためである。[台の数の上限の説明](https://docs.cloud.google.com/run/docs/configuring/max-instances)には、"this maximum setting can be exceeded for a brief period due to circumstances such as traffic spikes." とあり、急な混雑などで、短い間は上限を超えることがある。

## データベースへのつなぎ方

- アプリのサービスとジョブは、PostgreSQL につなぐドライバーで、Neon の直接の接続先（接続をまとめる中継を通さない接続先）につなぐ。専用のつなぐ部品は使わない。
- [Neon の接続の説明](https://neon.com/docs/connect/connection-pooling)には、"Direct connections are typically used for schema migrations" とある。このアプリは、起動のときに表を作る道具（Flyway）を動かし、持つ接続の数も少ないので、直接の接続先を使う。
- 通信は暗号化し、サーバーの証明書を確かめる（下の「接続先の指定の形」）。
- データベースのパスワードは、Secret Manager に置く。
- 手元と CI は、ふつうの PostgreSQL につなぐ。

### 接続先の指定の形

接続先は、アプリやイメージに書かず、起動する側の設定 `SPRING_DATASOURCE_URL` で渡す。接続先の値は、Issue、プルリクエスト、資料、作業の記録には書かない。形は次のとおりである（`<…>` は置き換える）。利用者とパスワードは、`SPRING_DATASOURCE_USERNAME` と `SPRING_DATASOURCE_PASSWORD` で渡し、接続先の指定には含めない。

```text
jdbc:postgresql://<直接の接続先>/<データベースの名前>?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory
```

- `sslmode=verify-full` は、暗号化してつなぎ、サーバーの証明書と名前を確かめる指定である。[PostgreSQL の JDBC ドライバーの説明](https://jdbc.postgresql.org/documentation/ssl/)には、"the server host name will be verified to make sure it matches the name stored in the server certificate." とある。
- `sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory` は、証明書の確かめに使う部品の指定である。同じ説明には、"uses the default java SSLFactory." とある。
- [Neon の安全なつなぎ方の説明](https://neon.com/docs/connect/connect-securely)には、"Neon recommends that you always use verify-full mode"、"Neon rejects connections that do not use SSL/TLS" とある。
- この指定でつながることは、手元で確かめた。
- 起動の記録（Cloud Logging）には、データベースの準備をする部品（Flyway）が接続先を出すことがある。利用者とパスワードは接続先に含めないので、受け入れる。

### 接続の数

接続の部品（HikariCP）が持つ接続の数の上限は、環境変数 `SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE` で、サービスを 5、ジョブを 2 にする（根拠なし。試運転の値）。

- 接続の部品の上限の初めの値は、1台で 10 である（[HikariCP の説明](https://github.com/brettwooldridge/HikariCP)の `maximumPoolSize` "Default: 10"）。上の値なら、新しい版への切り替えでサービスが2台重なり、ジョブが1つ動いていても、12 である。
- Neon が受け付ける数に収まる。[Neon の接続の説明](https://neon.com/docs/connect/connection-pooling)には、"On a 0.25 CU compute (112 max_connections), your application can open about 105 direct connections." とある（CU は、Neon の計算の大きさの単位）。

### データベースの守り

- Neon は、インターネットから届く場所にある。接続先と利用者とパスワードを知っていればつなげて、中身を読み書きできる。利用する人の情報、役割、ログインの状態も含むので、ほかの人になりすますこともできる。
- 接続元を絞る機能は、無料プランでは使えない（[Neon の IP Allow の説明](https://neon.com/docs/introduction/ip-allow) "IP Allow is a Neon Scale plan feature"）。これを受け入れる。
- データベースのパスワードは、Secret Manager と、責任者の手元のほかには置かない。
- 保存するときの暗号化について、[Neon の守りの説明](https://neon.com/docs/security/compliance)には、"All customer and sensitive data is encrypted using AES-256 encryption at rest." とある。
- Neon のプロジェクトに入れる人は、責任者だけにする。責任者のアカウントは、2段階の確認を有効にする（アカウントの設定で有効にできる。[Neon の守りの確認の一覧](https://neon.com/docs/security/security-checklist)）。

### データベースの大きさと利用者の権限

Neon の無料プランを使う。量の上限は次のとおりである（引用は、[Neon のプランの説明](https://neon.com/docs/introduction/plans)）。

| もの | 上限 | 使い切ったとき |
|---|---|---|
| 計算の時間 | "Free: 100 CU-hours/project/month (enough to run a 0.25 CU compute in a project for 400 hours/month)." | 次の期間か、有料にするまで、データベースにつなげない（"that project's compute is suspended until the next billing period or until you upgrade."） |
| 保存の量 | "1 GB/project" | 場所の要る操作が失敗し、書き込みができない（"operations that need more space, such as inserts, updates, and index builds, fail"）。消す操作はでき、データは消えない |
| 転送の量 | "Free: 5 GB per project per month" | 次の期間か、有料にするまで、データベースにつなげない（[転送の量の説明](https://neon.com/docs/introduction/network-transfer) "its compute is suspended"） |

- 保存の量の上限が、プロジェクトごとかブランチ（Neon の中の、データベースの分かれた版）ごとかは、ページの中で書き方が分かれている。
- 使わない時間が続くと、データベースは眠る（"Free: 5 min inactivity; cannot disable"）。起きるときの遅れは、[Neon のつなぐ時間の説明](https://neon.com/docs/connect/connection-latency)に "typically takes a few hundred milliseconds" とある。眠るときに、開いたままの接続がどうなるかは、確かめていない（公開の前の確認で見る）。
- データベースの利用者は、Neon が初めに作るものを使う。そのプロジェクトのデータベースの全体を扱える強い権限を持つ（試運転では、標準のまま使う）。[Neon の利用者の説明](https://neon.com/docs/manage/roles)には、画面や API で作った利用者は `neon_superuser` の一員になり、"they inherit the privileges assigned to this role." とある。

## アカウントと役割

アカウントは2つにし、それぞれに最小の役割だけを付ける。

| アカウント | 使うもの | 付ける役割 |
|---|---|---|
| アプリ用 | Cloud Run のサービスとジョブ（共用） | 読む秘密に対する Secret Manager Secret Accessor |
| Scheduler 用 | Cloud Scheduler | このジョブ1つを起こす権限だけ（プロジェクトの全体には付けない） |

- ジョブを起こせるのは、Scheduler 用のアカウントだけとする。だれでも起こせる設定にしない。アプリ用のアカウントには、ジョブを起こす権限を付けない（Google Cloud のプロジェクトを管理する人の権限は、この決まりの外である）。
- アプリ用のアカウントは共用にするので、ジョブの側も、利用する人の一覧の秘密を読める権限を持つ。これを受け入れる。渡す秘密は、下の「秘密の置き場所と渡し方」のとおり、要るものだけにする。
- データベースへは利用者とパスワードでつなぐので、データベースにつなぐための役割は付けない。
- 画面のサービスは、だれでも呼べる設定にする。

## 秘密の置き場所と渡し方

秘密は Secret Manager に置き、版を固定した環境変数で、アプリのサービスとジョブに渡す。要る秘密だけを渡す。

| 秘密 | アプリのサービス | ジョブ |
|---|---|---|
| メール送信の API の鍵 | 渡す | 渡す |
| データベースのパスワード | 渡す | 渡す |
| 利用する人の一覧（メールアドレスとパスワードのハッシュを含む） | 渡す | 渡さない（ジョブは、利用する人の登録をしない） |
| 知らせの宛先（`APP_MAIL_TO`。知らせを送る1つのメールアドレス） | 渡す | 渡す |

- [Cloud Run の秘密の手引き](https://docs.cloud.google.com/run/docs/configuring/services/secrets)は、"Google recommends storing this sensitive information in a secret you create in Secret Manager." とし、環境変数で渡すときは "Environment variables are resolved at instance startup time, so if you use this method, Google recommends that you pin the secret to a particular version" としている。
- 料金: [Secret Manager の料金](https://cloud.google.com/secret-manager/pricing)の無料の量は、請求アカウントごとに月 "Active secret versions | 6 versions"、"Access operations | 10,000 operations" である。秘密は4つである。古い版は消す（"Destroyed secret versions | Free"。無効にしただけの版は数えられる）。Cloud Run が環境変数として読むときに、読み出しの回数に数えられるかは、料金の資料に書かれていない。

## 外へのつなぎ

Cloud Run は、特別な設定がなくても外のインターネットに出られる（[固定の送信元アドレスの手引き](https://docs.cloud.google.com/run/docs/configuring/static-outbound-ip) "By default, Cloud Run workloads connect to external endpoints on the internet using a regional pool of dynamic IP addresses"）。データベース（Neon）にも、インターネットを通ってつなぐ。

## 公開の期間とデータ

- 公開の期間は決めない。確かめが終わったら閉じて、Google Cloud と Neon のものを消す。
- データベースのバックアップは、こちらでは取らない。Neon の側に過去の版が残る範囲は、[Neon のプランの説明](https://neon.com/docs/introduction/plans)に "Free: 6 hours, up to 1 GB of changes" とある。

## ジョブの起こし方とやり直し

- Cloud Scheduler の予定は1つだけ使い、シンガポールに置く。ジョブを、1日1回、日本時間の午前4時に起こす（時刻に根拠はない）。
- 予定の時間帯には、日本時間（`Asia/Tokyo`）を指定する。[予定の指定の説明](https://docs.cloud.google.com/scheduler/docs/configuring/cron-job-schedules)には、"The default time zone is UTC." とある。
- ジョブのやり直しは3回、1回の実行の時間の上限は10分にする。どちらも Cloud Run の初めの値だが、はっきり指定する。
  - [やり直しの回数の説明](https://docs.cloud.google.com/run/docs/configuring/max-retries): 初めの値は3で、0〜10を指定できる。"This setting applies per-task, not per-job."
  - [時間の上限の説明](https://docs.cloud.google.com/run/docs/configuring/task-timeout): "By default, each task runs for a maximum of 10 minutes"（上限は、やり直しの1回ごとに当たる）。
- Cloud Scheduler の側では、やり直さない（0回）。[やり直しの説明](https://docs.cloud.google.com/scheduler/docs/configuring/retry-jobs)には、"Default is 0." とある。
- ジョブの側でやり直すのは、1日1回なので、データベースに一度つなげなかっただけで、次の日まで何もされないことを防ぐためである。
- やり直しても、送れたことを書けた知らせは、もう一度送らない。送れたことを書けなかった知らせは、もう一度送り、2通以上届くことがある。届くのは決めた宛先だけなので、これを受け入れる（[決定の記録 0003](../adr/0003-notification-retry.md)）。

## ジョブの料金

[Cloud Run の料金](https://cloud.google.com/run/pricing)による。

- ジョブは、起こした台が動いていた時間の全体に料金がかかり、1回の実行は最低1分で数えられる（"Cloud Run jobs are billed at the Instance-based billing rate, for the entire lifetime of any instance started, with a minimum of 1 minute."）。
- ジョブの無料の量は、月 240,000 vCPU 秒と 450,000 GiB 秒である（us-central1 の料金を基準にし、請求アカウントごとに合算する）。
- CPU が 1 で、1日1回起こし、毎回1分以内に終わる場合、30日では 1,800 vCPU 秒となり、無料の量の1%未満である。ただし、シンガポールは "Tier 2 pricing" の地域で、無料の量は "applied as a spending based discount using Tier 1 pricing." とされるので、秒数のままの換算にはならない。ジョブに割り当てる CPU とメモリーの量は、公開の手順で決める。
- やり直した分の料金がどうなるかは、確かめていない。

Cloud Scheduler の料金は、[Cloud Scheduler の料金](https://cloud.google.com/scheduler/pricing)に "Each Google billing account gets 3 jobs per month free."、"A job is not billed for individual executions." とある。使う予定は1つである。

## 載せ直し

公開しているアプリを新しい版に替えることを、載せ直しという。データベースの中身はそのまま使うので、表の変え方は、[テーブル定義書](tables.md)の「表の変え方」のとおりにする。載せ直しをどう確かめるかは、[テスト計画書](../05-test-plan/test-plan.md)の「載せ直しの確認」に書く。

### 載せ直しの順番

1. サービスを、新しい版のイメージに載せ直す。
2. 画面で、新しい版が動くことを確かめる。
3. ジョブを、新しい版のイメージに替える。

- イメージは、ダイジェスト（中身の番号）で指定する。
- 載せ直しの前と後で、サービスとジョブの設定を読み戻して比べる。公開の状態、起こせる人、秘密の渡し方、台の数の上限などが、イメージのほかは変わっていないことを確かめる。指定しなかった設定が引き継がれるかは、[載せ方の手引き](https://docs.cloud.google.com/run/docs/deploying)で見つけられていない。
- サービスとジョブは同じイメージを使う決まりだが、この順番の間と、サービスだけを戻している間は、違ってよい。

### 戻し方

- サービスは、前の版（Cloud Run ではリビジョン）に、通信をすべて向ける。

  ```text
  gcloud run services update-traffic SERVICE --to-revisions REVISION=100
  ```

- ジョブは、前のイメージに替える。
- データベースは戻さない。
- 前の版に向けたあとは、次に載せた版に、自動では通信が向かない。[版の切り替えと戻し方の説明](https://docs.cloud.google.com/run/docs/rollouts-rollbacks-traffic-migration)に "all subsequent deployments use that traffic split pattern going forward." とある。直した版を載せたら、最新の版に向け直す。

  ```text
  gcloud run services update-traffic SERVICE --to-latest
  ```

- 戻してよいのは、使う秘密の版が残っていて、安全の直しより前でない版だけである。

### 失敗したとき

- 新しい版が起動しなかったら、載せ直しをやめ、通信が前の版に向いていることを読み戻して確かめる。向いていなければ、前の版に向ける。[Cloud Run の仕組み](https://docs.cloud.google.com/run/docs/resource-model)には "Cloud Run automatically routes requests as soon as possible to the latest healthy service revision." とあるが、起動に失敗したときに通信が前の版に残ると、はっきり書いた箇所は見つけていないので、読み戻して確かめる。
- 表の変更は、1つのファイルが1つのトランザクションで動き、失敗すると戻る（[テーブル定義書](tables.md)の「表の変え方」）。
- 原因を直してから、載せ直しをやり直す。

## 公開の前に確かめること

資料と手元で分かったことは、次のとおりである。

- 同じイメージから、サービスも、ジョブ（要求を受けるサーバーを立てず、処理をして終わる）も起こせる。ジョブは、処理ができたら終了の番号 0、データベースにつなげないときは 0 でない番号で終わる（手元の Docker と、使い捨ての PostgreSQL で確かめた）。
- 上の接続先の指定の形で、Neon につながること（手元で確かめた）。
- ジョブの料金のかかり方（上の「ジョブの料金」。料金の資料による）。

Cloud Run の上で、まだ確かめることは、次のとおりである。

- ジョブが、サービスと同じイメージで実行でき、終わること。
- サービスとジョブが、上の接続先の指定で Neon につながること。
- Cloud Scheduler が、ジョブを起こせること。
- データベースが眠ったあとの最初の操作が、エラーにならないこと。サービスが接続を開いたままのときに、データベースが眠るか。
- ジョブの実際の料金（請求の画面）。
