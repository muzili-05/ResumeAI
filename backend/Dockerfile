FROM maven:3.9-eclipse-temurin-17 AS build

WORKDIR /workspace
COPY deploy/maven-settings.xml /root/.m2/settings.xml
COPY pom.xml ./
RUN mvn -B -ntp dependency:go-offline
COPY src ./src
RUN mvn -B -ntp -DskipTests package

FROM eclipse-temurin:17-jre-jammy

RUN apt-get update \
    && apt-get install --no-install-recommends -y curl fontconfig fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system resumeai \
    && useradd --system --gid resumeai --home-dir /app --shell /usr/sbin/nologin resumeai

WORKDIR /app
COPY --from=build /workspace/target/resumeai-app-*.jar /app/app.jar
RUN mkdir -p /app/data/resumes && chown -R resumeai:resumeai /app

USER resumeai
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
