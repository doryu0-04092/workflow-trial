# 役割: アプリを Cloud Run に載せるためのコンテナのイメージ(アプリを動かすのに要るものをひとまとめにしたもの)の作り方。
# 存在理由: 画面と API のサービスと、知らせ直しのジョブが、同じイメージを使う。違いは起動の指定(環境変数)だけにする。
# 作り方の決まりは docs/04-design/architecture.md の「コンテナのイメージ」にある。
# 秘密、接続先、起動の指定(SPRING_PROFILES_ACTIVE)は、ここに書かない。秘密は ARG でも渡さない。起動する側が渡す。
#
# 元のイメージは、ダイジェスト(中身の番号)で固定する。同じ名前のまま中身がすり替わらないようにするため。
# Java の版は、CI(.github/workflows/ci.yml)と同じ 21.0.13+9 にそろえる。上げるときは一緒に直す。

# ---- 組み立てる段(JDK) ----
# AS は、この段に名前を付ける書き方。下の動かす段が、名前を指して出力だけを取り出す
FROM eclipse-temurin:21.0.13_9-jdk-noble@sha256:bc12ebd88ffa6dda0092940e179365b05aef8d813b867f9df5a1f168c9a44feb AS build

# Maven Wrapper(mvnw)は、unzip がないと、取りに行くものを zip から tar.gz に替える。
# 照合用の値(distributionSha256Sum)は zip のものなので、照合に失敗する。そのため、この段にだけ unzip を入れる
RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /workspace
# 組み立てに要るものだけを、名前を挙げて写す
COPY mvnw pom.xml ./
COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
COPY src/main/ src/main/

# テストは CI の別の手順で流すので、ここでは組み立ても実行もしない
RUN ./mvnw -B -ntp -Dmaven.test.skip=true package

# jar を展開して、部品(lib/)とアプリ本体を分ける(Spring Boot の手引きの形)。
# --layers は、中身の変わりやすさで置き場所を分ける指定。下で別々に写すと、変わらない部分を使い回せる
WORKDIR /builder
RUN cp /workspace/target/*.jar application.jar \
    && java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# ---- 動かす段(JRE) ----
FROM eclipse-temurin:21.0.13_9-jre-noble@sha256:b4f9d2a0bc273417cf5219b7b832bbf0493ed500b7b57d5001d9f83374659060

# 管理者でない利用者を作る。アプリが乗っ取られても、コンテナの中の管理者の権限を使えないようにするため
RUN useradd --system --uid 10001 --no-create-home app

WORKDIR /application
COPY --from=build /builder/extracted/dependencies/ ./
COPY --from=build /builder/extracted/spring-boot-loader/ ./
COPY --from=build /builder/extracted/snapshot-dependencies/ ./
COPY --from=build /builder/extracted/application/ ./

# メモリー: Java が使うヒープの上限を、コンテナに割り当てたメモリーの 50% にする(根拠なし。試運転の値)。
# 起動する側で、この環境変数を差し替えられる
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50"

# 番号で指定する(起動する側が、管理者でないことを番号で確かめられる)
USER 10001

# シェルを挟まずに java を直接起こす。終了の番号と停止の合図が、そのまま届くようにするため
ENTRYPOINT ["java", "-jar", "application.jar"]
