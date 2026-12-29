# syntax=docker/dockerfile:1
FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /app
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle ./gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon dependencies > /dev/null
COPY src ./src
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon bootJar -x test \
	&& java -Djarmode=tools -jar build/libs/*.jar extract --layers --destination extracted \
	&& mv extracted/application/*.jar extracted/application/prism.jar

FROM eclipse-temurin:25-jre-noble
RUN apt-get update \
	&& apt-get install -y --no-install-recommends curl \
	&& rm -rf /var/lib/apt/lists/* \
	&& useradd --system --uid 10001 --no-create-home prism \
	&& mkdir -p /tmp/prism /var/lib/prism/geo \
	&& chown prism:prism /tmp/prism /var/lib/prism/geo
WORKDIR /app
COPY --from=build --chown=prism:prism /app/extracted/dependencies/ ./
COPY --from=build --chown=prism:prism /app/extracted/spring-boot-loader/ ./
COPY --from=build --chown=prism:prism /app/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=prism:prism /app/extracted/application/ ./
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseCompactObjectHeaders -XX:G1PeriodicGCInterval=60000 -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30 -Djava.io.tmpdir=/tmp/prism"
USER prism
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
	CMD curl -fsS http://localhost:8080/actuator/health/liveness || exit 1
ENTRYPOINT ["java", "-jar", "prism.jar"]
