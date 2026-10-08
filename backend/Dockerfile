FROM maven:3.9-eclipse-temurin-17 AS build

WORKDIR /workspace
COPY deploy/maven-settings.xml /root/.m2/settings.xml
# 先只复制各模块 POM 预取依赖，源码变化时可复用这一层缓存。
COPY pom.xml ./
COPY ai-contract/pom.xml ai-contract/
COPY platform-common/pom.xml platform-common/
COPY ai-core/pom.xml ai-core/
COPY career-ai-service-app/pom.xml career-ai-service-app/
COPY career-service-app/pom.xml career-service-app/
RUN mvn -B -ntp dependency:go-offline
COPY ai-contract/src ai-contract/src
COPY platform-common/src platform-common/src
COPY ai-core/src ai-core/src
COPY career-service-app/src career-service-app/src
RUN mvn -B -ntp -DskipTests -pl career-service-app -am package

FROM eclipse-temurin:17-jre-jammy

RUN apt-get update \
    && apt-get install --no-install-recommends -y curl fontconfig fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system resumeai \
    && useradd --system --gid resumeai --home-dir /app --shell /usr/sbin/nologin resumeai

WORKDIR /app
COPY --from=build /workspace/career-service-app/target/career-service-app-0.0.1-SNAPSHOT.jar /app/app.jar
RUN mkdir -p /app/data/resumes && chown -R resumeai:resumeai /app

USER resumeai
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
