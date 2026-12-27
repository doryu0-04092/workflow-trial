# ADR 0005: テストで使うデータベースの決め方

## 状態

決定

## 背景

このシステムは、データを PostgreSQL に置く。テストは、手元のメモリの上だけで速く動かしたい一方で、本物のデータベースとの違いによる不具合も見つけたい。単体のテストと、E2E テスト（バックエンドからデータベースまでを通すテスト。画面は除く）で、どのデータベースを使うかを決める。テストの段は、[テスト計画書](../05-test-plan/test-plan.md)にまとめる。

## 選択肢

### 案1: 単体も E2E も H2 を使う

H2 は、メモリの上で動くデータベースである。PostgreSQL に似せる設定がある。

- 長所: 速い。データベースを別に立てなくてよい。
- 短所: 本物の PostgreSQL との違いを確かめられない。

### 案2: 単体は H2、E2E は本物の PostgreSQL を CI のサービスのコンテナで立てる

サービスのコンテナは、CI（GitHub の上で自動でテストを動かす仕組み）で、テストの間だけデータベースを立てる機能である。

- 長所: 単体のテストは、手元のメモリの上だけで動く。E2E テストは、本物の PostgreSQL の動きを確かめられる。
- 短所: 手元で E2E テストを動かすには、PostgreSQL を別に立てる必要がある。手元と CI で、立て方が違う。

### 案3: E2E を Testcontainers で行う

Testcontainers は、テストのプログラムからデータベースを立てる道具である。

- 長所: 手元と CI で、同じ書き方になる。
- 短所: この道具の公式の説明に、GitHub の CI の上で動くとは書かれていない。

### 案4: E2E を Cloud SQL につなぐ

- 長所: 本番に一番近い。
- 短所: CI にデータベースのパスワードを渡すことになる。料金がかかる。作りが重い。

## 推奨

案2を推奨する。単体のテストを手元のメモリの上だけで動かせて、本物の PostgreSQL との違いは E2E テストで確かめられる。

## 決めたこと

案2にする。

- H2 は、テストのときだけ使い、本番のアプリには入れない（Maven の依存の範囲を `test` にする）。
- 単体のテストで、データベースが要るものは、H2 をメモリの上で使う（`jdbc:h2:mem:`）。PostgreSQL に似せる設定は、`MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH` とする。結合のテスト（部品をつないで確かめるテスト）で、データベースが要るものも、同じ H2 を同じ設定で使う（このことは、結合のテストの段を決めたときに、あとから決めた）。
- E2E テストは、本物の PostgreSQL 18 を使う。CI では、GitHub のサービスのコンテナで立てる。手元で動かしたいときだけ、Docker Desktop で PostgreSQL を立てる。
- CI のサービスのコンテナに渡すパスワードは、その場限りの試験の値とし、本物の秘密と同じ値にしない。
- リポジトリと表の作りのテストは、全体を通さないので、E2E テストから結合のテストに分け直した（テストの置き場所を分けたときに、あとから決めた）。リポジトリ、表の作り、接続の結合のテストは、結合のテストで H2 を使う上の決まりの例外で、本物の PostgreSQL 18 を使う。使うデータベースは、分け直す前と変わらない。

## 理由

- H2 の似せる設定は、違いの一部だけを埋めるものである。[H2 の説明](https://www.h2database.com/html/features.html#compatibility)に、"However, only a small subset of the differences between databases are implemented in this way." とある。そのため、H2 だけでは、本物で動くことを確かめられない。
- GitHub のサービスのコンテナは、公式の手引きがある。[PostgreSQL のサービスのコンテナの手引き](https://docs.github.com/en/actions/use-cases-and-examples/using-containerized-services/creating-postgresql-service-containers)に、"If you are using GitHub-hosted runners, you must use an Ubuntu runner." とある。CI は、Ubuntu の実行環境を使う。
- Testcontainers の[対応する環境の説明](https://java.testcontainers.org/supported_docker_environment/)には、"Docker on Linux" で試しているとあるが、GitHub Actions の名前は出てこない。
- Cloud SQL につなぐ案は、秘密と料金の扱いが増える割に、この試運転で確かめたいことは案2で足りる。

H2 で、ログインの状態の表の列の型（bytea）や、空白だけの内容を拒む制約が、そのまま動くかは、実装のときに確かめる。
