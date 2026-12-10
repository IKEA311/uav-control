# ---------- 构建阶段一：Vue 3 前端 ----------
FROM node:22-alpine AS web
WORKDIR /web

# 国内拉依赖慢：用 npmmirror。不需要就删掉 --registry 参数
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund --registry=https://registry.npmmirror.com

COPY web/ ./
# 产物按 vite.config.js 落到 /src/main/resources/static
RUN npm run build

# ---------- 构建阶段二：Maven + JDK 17 ----------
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
  '</settings>' > /build/settings.xml

COPY pom.xml .
COPY src ./src
# 用容器里现编的前端覆盖仓库里那份，保证镜像里的界面与源码一致
COPY --from=web /src/main/resources/static ./src/main/resources/static
RUN mvn -B -s /build/settings.xml -DskipTests package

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
