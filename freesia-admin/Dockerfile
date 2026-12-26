# syntax=docker/dockerfile:1
FROM maven:3.9.16-eclipse-temurin-25 AS build
WORKDIR /workspace
# target 只在本次构建中可写，缓存层只保留可执行包。测试由独立检查执行。
RUN --mount=type=bind,target=/workspace,rw \
    --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -Dmaven.test.skip=true -pl freesia-server -am package \
    && cp freesia-server/target/freesia-admin.jar /freesia-admin.jar

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S freesia && adduser -S -D -H -G freesia freesia \
    && mkdir -p /var/lib/freesia/mail-owner /var/lib/freesia/files /var/log/freesia \
    && chown freesia:freesia /var/lib/freesia/mail-owner /var/lib/freesia/files /var/log/freesia \
    && chmod 0700 /var/lib/freesia/mail-owner /var/lib/freesia/files /var/log/freesia
WORKDIR /app
COPY --from=build --chown=freesia:freesia /freesia-admin.jar ./freesia-admin.jar
USER freesia
EXPOSE 8080
# 参数可由 compose run freesia-admin bootstrap-admin ... 追加，普通启动不自动创建账号。
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-jar", "/app/freesia-admin.jar"]
