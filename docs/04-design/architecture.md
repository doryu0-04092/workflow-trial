# システム構成図: 経費の申請と承認

言葉の意味は、[用語集](../glossary.md)にまとめる。
この資料は、[要件定義書](../02-system-requirements/system-requirements.md)と仕様の資料を受けて、どの部品をどこに置き、どうつなぐかを決める。中の処理の進め方は、[処理の設計書](processing.md)にまとめる。データの表は、[テーブル定義書](tables.md)にまとめる。

## 構成図

```mermaid
flowchart TB
    Browser["利用する人のブラウザー"]

    subgraph GCP["Google Cloud（地域は東京）"]
        Service["Cloud Run のサービス（画面と API）<br>だれでも呼べる、台の数の上限は1台<br>アプリ用のアカウントで動く"]
        Scheduler["Cloud Scheduler（10分ごと）<br>Scheduler 用のアカウントで起こす"]
        Job["Cloud Run のジョブ（知らせ直しと片付け）<br>ジョブ用のアカウントで動く"]
        SQL[("Cloud SQL<br>PostgreSQL 18（Enterprise）<br>許可するネットワークは登録しない")]
        Secret["Secret Manager（秘密の置き場所）"]
        Logging["Cloud Logging（記録をためる）"]
    end

    Resend["Resend（メール送信のサービス）"]

    Browser -->|"HTTPS"| Service
    Scheduler -->|"ジョブを起こす"| Job
    Service -->|"Cloud SQL Java Connector"| SQL
    Job -->|"Cloud SQL Java Connector"| SQL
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
| Cloud Scheduler | 10分ごと（毎時0分、10分、20分、30分、40分、50分）に、ジョブを起こす。 |
| Cloud SQL | データベース。PostgreSQL 18、Enterprise。 |
| Secret Manager | 秘密を預かる。 |
| Resend | 知らせのメールを送る。[決定の記録 0002](../adr/0002-mail-service.md) に、選んだ理由を書く。 |
| Cloud Logging | アプリの記録をためる。 |

## コンテナのイメージ

アプリを動かすのに要るものをひとまとめにしたもの（コンテナのイメージ）は、1つだけ作る。サービスとジョブは同じイメージを使い、起動の指定だけを変える（ジョブは、環境変数 `SPRING_PROFILES_ACTIVE=job` を渡す。[処理の設計書](processing.md)の「ジョブの起動と終了の番号」）。[ジョブを作る手引き](https://docs.cloud.google.com/run/docs/create-jobs)のとおり、ジョブはコンテナのイメージを指定して作る。[コンテナの決まり](https://docs.cloud.google.com/run/docs/container-contract)には、ジョブについて "the container must exit with exit code 0 when the job has successfully completed, and exit with a non-zero exit code when the job has failed."、"the container shouldn't listen on a port or start a web server." とある。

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

Cloud Run のサービスとジョブ、Cloud Scheduler、Cloud SQL は、東京に置く。根拠は、利用する人が日本にいることだけである。

PostgreSQL 18 は、Cloud SQL の既定の版である（[Cloud SQL の版の一覧](https://docs.cloud.google.com/sql/docs/db-versions)で、PostgreSQL 18 に "(default)" が付いている）。

## サービスの台の数の上限

Cloud Run のサービスの台の数の上限は、1台にする（根拠なし。試運転の値）。ログインを大量に送られたときに、パスワードの照合で使うメモリーが、台の数だけ増えないようにするためである。[台の数の上限の説明](https://docs.cloud.google.com/run/docs/configuring/max-instances)には、"this maximum setting can be exceeded for a brief period due to circumstances such as traffic spikes." とあり、急な混雑などで、短い間は上限を超えることがある。

## データベースへのつなぎ方

- アプリのサービスとジョブは、Cloud SQL Java Connector（Java から Cloud SQL につなぐ部品）でつなぐ。[Cloud Run から Cloud SQL につなぐ手引き](https://docs.cloud.google.com/sql/docs/postgres/connect-run)には、"Unix sockets are not natively supported in Java, so it is necessary to use the Cloud SQL Java Connector to connect." とある。
- 内部だけの IP アドレスは、専用のネットワークの準備が要るので使わない。
- データベースの外からつないでよいネットワーク（許可するネットワーク）は、1つも登録しない。
- つなげるのは、Cloud SQL につなぐ役割（Cloud SQL Client）を付けたアカウント（アプリのサービスのアカウントと、ジョブのアカウント）だけとし、この部品を通してつなぐ。
- つなぐ部品は、`postgres-socket-factory` を、版を固定して `pom.xml` に置く。接続先の指定に `socketFactory` がないとき（手元と CI）は働かないので、ふつうの PostgreSQL につなぐ形は変わらない。

### 接続先の指定の形

接続先は、アプリやイメージに書かず、起動する環境から `SPRING_DATASOURCE_URL` で渡す。形は、[つなぐ部品の公式の説明](https://github.com/GoogleCloudPlatform/cloud-sql-jdbc-socket-factory/blob/main/docs/jdbc.md)のとおりで、次のようになる（`<…>` は、作ったものの名前に置き換える）。利用者とパスワードは、`SPRING_DATASOURCE_USERNAME` と `SPRING_DATASOURCE_PASSWORD` で渡す。

```text
jdbc:postgresql:///<データベースの名前>?socketFactory=com.google.cloud.sql.postgres.SocketFactory&cloudSqlInstance=<接続名>&cloudSqlRefreshStrategy=lazy
```

- `cloudSqlRefreshStrategy=lazy` は、同じ説明の "When the connector runs in Cloud Run, App Engine Standard, or Cloud Functions, the connector should be configured to use the `lazy` refresh strategy instead of the default `background` strategy." による。

### 接続の数

接続の部品（HikariCP）が持つ接続の数の上限は、環境変数 `SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE` で、サービスを 5、ジョブを 2 にする（根拠なし。試運転の値）。

- データベース（`db-f1-micro`）が受け付ける接続の数の初めの値は 25 である（[Cloud SQL のフラグ](https://docs.cloud.google.com/sql/docs/postgres/flags)の `max_connections` の表 "tiny (~0.5) | 25"）。
- PostgreSQL は、そのうち 3 を管理者用に残すのが初めの値である（[接続の設定](https://www.postgresql.org/docs/18/runtime-config-connection.html)の `superuser_reserved_connections` "The default value is three connections."）。Cloud SQL 自身が使う接続の数は、確かめていない。
- 接続の部品の上限の初めの値は、1台で 10 である（[HikariCP の説明](https://github.com/brettwooldridge/HikariCP)の `maximumPoolSize` "Default: 10"）。新しい版への切り替えでサービスの台が重なると、初めの値のままでは足りなくなりうる。上の値なら、サービスが2台重なり、ジョブが1つ動いていても、12 である。

### データベースの大きさと利用者の権限

- データベースの大きさは、いちばん小さい構成（`db-f1-micro`）にする。[インスタンスの設定](https://docs.cloud.google.com/sql/docs/postgres/instance-settings)には、`db-f1-micro` と `db-g1-small` は SLA（止まらないことの約束）の対象でなく、試験と開発向けである旨がある。作る前に、費用と一緒にもう一度確かめる。
- データベースの利用者の権限は、作ったときのままにする。[利用者の説明](https://docs.cloud.google.com/sql/docs/postgres/users)には、"When you create a built-in PostgreSQL user in Cloud SQL for PostgreSQL and don't assign any database roles, the user is granted the cloudsqlsuperuser role automatically." とある。

## アカウントと役割

アカウントは3つに分け、それぞれに最小の役割だけを付ける。

| アカウント | 使うもの | 付ける役割 |
|---|---|---|
| アプリ用 | Cloud Run のサービス | Cloud SQL Client。読む秘密に対する Secret Manager Secret Accessor |
| ジョブ用 | Cloud Run のジョブ | Cloud SQL Client。読む秘密に対する Secret Manager Secret Accessor |
| Scheduler 用 | Cloud Scheduler | ジョブを起こす権限だけ |

- ジョブを起こせるのは、Scheduler 用のアカウントだけとする。だれでも起こせる設定にしない。アプリ用とジョブ用のアカウントには、ジョブを起こす権限を付けない（Google Cloud のプロジェクトを管理する人の権限は、この決まりの外である）。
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

Cloud Run は、特別な設定がなくても外のインターネットに出られる（[固定の送信元アドレスの手引き](https://docs.cloud.google.com/run/docs/configuring/static-outbound-ip) "By default, Cloud Run workloads connect to external endpoints on the internet using a regional pool of dynamic IP addresses"）。

## 公開の期間とデータ

- 公開は、期間を区切る。試し終わったら、データベースを含めて、Google Cloud のものを消す。
- データベースのバックアップは取らない。

## ジョブの料金

[Cloud Run の料金](https://cloud.google.com/run/pricing)による。

- ジョブは、起こした台が動いていた時間の全体に料金がかかり、1回の実行は最低1分で数えられる（"Cloud Run jobs are billed at the Instance-based billing rate, for the entire lifetime of any instance started, with a minimum of 1 minute."）。
- ジョブの無料の量は、月 240,000 vCPU 秒と 450,000 GiB 秒である（us-central1 の料金を基準にし、請求アカウントごとに合算する）。
- CPU が 1 で、10分ごとに起こし、毎回1分以内に終わる場合、30日では 4,320回で 259,200 vCPU 秒となり、無料の量を少し超える。14日では 2,016回で 120,960 vCPU 秒となり、収まる。ジョブに割り当てる CPU とメモリーの量は、公開の手順で決める。

## 公開の前に確かめること

資料と手元で分かったことは、次のとおりである。

- 同じイメージから、サービスも、ジョブ（要求を受けるサーバーを立てず、処理をして終わる）も起こせる。ジョブは、処理ができたら終了の番号 0、データベースにつなげないときは 0 でない番号で終わる（手元の Docker と、使い捨ての PostgreSQL で確かめた）。
- ジョブの料金のかかり方（上の「ジョブの料金」。料金の資料による）。

Cloud Run の上で、まだ確かめることは、次のとおりである。

- ジョブが、サービスと同じイメージで実行でき、終わること。
- サービスとジョブが、上の接続先の指定で Cloud SQL につながること（手元では確かめられない）。
- ジョブの実際の料金（請求の画面）。
