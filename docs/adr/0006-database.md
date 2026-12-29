# ADR 0006: 公開で使うデータベース

## 状態

決定

## 背景

このシステムは、データを PostgreSQL に置く。公開のときのデータベースは、初めは Cloud SQL（Google のデータベースのサービス）にしていた。この規模の試運転には、常に動かしておくデータベースが過剰なので、選び直す。

## 比べた候補

| 候補 | 分かったこと |
|---|---|
| Neon の無料プラン | PostgreSQL を借りられる、Google Cloud の外のサービス。PostgreSQL 18 とシンガポールの地域を使える。使わない時間が続くと眠る。計算の時間、保存の量、転送の量に上限がある。インターネットから届く場所にある |
| Cloud SQL | Google Cloud のデータベースのサービス。前の構成では、PostgreSQL 18（Enterprise）のいちばん小さい構成（`db-f1-micro`）を東京に置く形にしていた。許可するネットワークを登録せず、専用の部品を通してつなぐ形にしていた |

## 決めたこと

- Neon の無料プランにする。版は PostgreSQL 18、地域はシンガポールとする。
- それに合わせて、アプリのサービスとジョブもシンガポールに置き、ジョブは1日1回にし、アカウントは2つにする。Cloud SQL につなぐ部品は、アプリから外す。
- 細かい構成、量の上限、公式の資料の引用は、[システム構成図](../04-design/architecture.md)にまとめる。

## 理由

- この規模の試運転には、常に動かしておくデータベースが過剰である。
- アプリが持つ接続の数の上限（サービス 5、ジョブ 2）は、Neon が受け付ける数に収まる。[Neon の接続の説明](https://neon.com/docs/connect/connection-pooling)には、"On a 0.25 CU compute (112 max_connections), your application can open about 105 direct connections." とある（CU は、Neon の計算の大きさの単位）。

## Cloud SQL との守りの違い

| 見るところ | Cloud SQL（前の構成） | Neon の無料プラン |
|---|---|---|
| つなげる相手 | 許可するネットワークを登録せず、Cloud SQL につなぐ役割を付けたアカウントだけが、専用の部品を通してつなぐ | インターネットから届く。接続先と利用者とパスワードを知っていればつなげる |
| 接続元を絞る機能 | 許可するネットワークで絞れる（1つも登録しない形にしていた） | 無料プランでは使えない（[IP Allow の説明](https://neon.com/docs/introduction/ip-allow) "IP Allow is a Neon Scale plan feature"） |

Neon との通信は暗号化し、サーバーの証明書を確かめる。[Neon の安全なつなぎ方の説明](https://neon.com/docs/connect/connect-securely)には、"Neon recommends that you always use verify-full mode"、"Neon rejects connections that do not use SSL/TLS" とある。

## 受け入れること

1. データベースは、インターネットから届く場所にある。接続先と利用者とパスワードを知っていればつなげて、中身を読み書きできる。利用する人の情報、役割、ログインの状態も含むので、ほかの人になりすますこともできる。パスワードは、秘密の置き場所（Secret Manager）と、責任者の手元のほかには置かない。
2. アカウントを共用にするので、ジョブも、利用する人の一覧の秘密を読める権限を持つ。
3. 無料の量を使い切ると、止まる。計算の時間と転送の量では、次の期間までデータベースにつなげなくなる。保存の量では、書き込みができなくなる（[Neon のプランの説明](https://neon.com/docs/introduction/plans)と[転送の量の説明](https://neon.com/docs/introduction/network-transfer)による。引用は構成図にある）。

## 未確認のこと（公開の前に確かめる）

- データベースが眠るときに、開いたままの接続がどうなるか。
- Cloud Run の上のサービスとジョブが、Neon につながること。接続先の指定の形でつながることは、手元で確かめた。
