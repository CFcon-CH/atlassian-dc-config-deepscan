FROM node:24.11.1-bookworm-slim AS node
FROM maven:3.9-eclipse-temurin-21 AS java21
FROM maven:3.9-eclipse-temurin-17
COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY --from=java21 /opt/java/openjdk /opt/java21
RUN apt-get update && apt-get install -y --no-install-recommends git python3 unzip curl && rm -rf /var/lib/apt/lists/*
RUN mkdir /opt/groovy /opt/jacoco && curl -fsSL --retry 2 --max-time 120 -o /tmp/groovy.zip https://repo.maven.apache.org/maven2/org/codehaus/groovy/groovy-binary/3.0.21/groovy-binary-3.0.21.zip && unzip -q /tmp/groovy.zip -d /opt/groovy && rm /tmp/groovy.zip
RUN curl -fsSL --retry 2 -o /opt/jacoco/org.jacoco.agent-0.8.13-runtime.jar https://repo.maven.apache.org/maven2/org/jacoco/org.jacoco.agent/0.8.13/org.jacoco.agent-0.8.13-runtime.jar && curl -fsSL --retry 2 -o /opt/jacoco/org.jacoco.cli-0.8.13-nodeps.jar https://repo.maven.apache.org/maven2/org/jacoco/org.jacoco.cli/0.8.13/org.jacoco.cli-0.8.13-nodeps.jar
ENV JAVA_HOME_21_X64=/opt/java21 JACOCO_DIR=/opt/jacoco GITHUB_ACTIONS=true
