# ---------- 构建阶段：Maven + JDK 17 ----------
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# 国内拉依赖慢：用阿里云镜像。不需要就删掉这段和下面 mvn 命令里的 -s 参数
RUN printf '%s\n' \
  '<settings xmlns="http://maven.apache.org/SETTINGS/1.0.0">' \
  '  <mirrors>' \
  '    <mirror>' \
  '      <id>aliyun</id>' \
  '      <mirrorOf>central</mirrorOf>' \
  '      <url>https://maven.aliyun.com/repository/public</url>' \
  '    </mirror>' \
  '  </mirrors>' \
  '</settings>' > /root/.m2/settings.xml

COPY pom.xml .
COPY src ./src
RUN mvn -B -s /root/.m2/settings.xml -DskipTests package

# ---------- 运行阶段：JRE 17 ----------
FROM eclipse-temurin:17-jre
WORKDIR /app

# curl 只给 healthcheck 用
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/*

COPY --from=build /build/target/uav-control-0.1.0.jar /app/app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
