# Built on the developer laptop (online). Nothing is built on the target machine.
FROM --platform=linux/amd64 maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /src
# No "dependency:go-offline": it also fetches the OPTIONAL dependencies of flyway-core (Google
# Cloud, AWS) and the extra repositories their POMs declare, which is slow and flaky. "package"
# downloads only what the build needs; the cache mount keeps ~/.m2 between builds.
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -DskipTests package

FROM --platform=linux/amd64 eclipse-temurin:21.0.8_9-jre-alpine
RUN addgroup -S app && adduser -S -G app -u 10001 app
WORKDIR /app
COPY --from=build /src/target/geofence-api.jar /app/app.jar
USER 10001
ENV JAVA_OPTS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080 8081
HEALTHCHECK --interval=5s --timeout=3s --start-period=60s --retries=3 CMD wget -qO- http://127.0.0.1:8080/health >/dev/null || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
