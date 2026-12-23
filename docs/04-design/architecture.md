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
| 利用する人の一覧（送り先のメールアドレスとパスワードのハッシュを含む） | 渡す | 渡さない（知らせの送り先は、データベースから読む） |

- [Cloud Run の秘密の手引き](https://docs.cloud.google.com/run/docs/configuring/services/secrets)は、"Google recommends storing this sensitive information in a secret you create in Secret Manager." とし、環境変数で渡すときは "Environment variables are resolved at instance startup time, so if you use this method, Google recommends that you pin the secret to a particular version" としている。
- 料金: [Secret Manager の料金](https://cloud.google.com/secret-manager/pricing)の無料の量は、請求アカウントごとに月 "Active secret versions | 6 versions"、"Access operations | 10,000 operations" である。秘密は3つである。古い版は消す（"Destroyed secret versions | Free"。無効にしただけの版は数えられる）。Cloud Run が環境変数として読むときに、読み出しの回数に数えられるかは、料金の資料に書かれていない。

## 外へのつなぎ

Cloud Run は、特別な設定がなくても外のインターネットに出られる（[固定の送信元アドレスの手引き](https://docs.cloud.google.com/run/docs/configuring/static-outbound-ip) "By default, Cloud Run workloads connect to external endpoints on the internet using a regional pool of dynamic IP addresses"）。

## 公開の前に確かめること

- ジョブが、サービスと同じアプリのまとまり（コンテナのイメージ）を使えるか。使う形を考えているが、確かめていない。
- ジョブの料金のかかり方。
