FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY src/main/ src/main/
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp package && mkdir /app && cd /app && jar xf /build/target/qingxiu.war

FROM node:22-bookworm-slim AS ai
WORKDIR /home/node/ai-service
COPY ai-service/package*.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --omit=dev --no-audit --no-fund
COPY ai-service/src/ src/
USER node
CMD ["node", "src/server.mjs"]

FROM tomcat:10.1-jre17-temurin AS web
ENV AVATAR_DIR=/var/lib/qingxiu/avatars
RUN mkdir -p conf/Catalina/localhost "$AVATAR_DIR" && chown 10001:10001 "$AVATAR_DIR"
COPY --from=build /app/ webapps/ROOT/
USER 10001:10001
EXPOSE 8080
