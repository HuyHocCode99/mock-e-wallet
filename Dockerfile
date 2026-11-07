# syntax=docker/dockerfile:1
# Mock E-Wallet backend image (Task 21). Build: docker compose build app (or docker build -t mock-ewallet-app .)

# ---------------------------------------------------------------- stage 1: build (Maven + JDK 17)
# Everything here (Maven, javac, sources, ~/.m2) is thrown away: only the extracted jar layers
# are copied into the runtime image.
FROM maven:3.9.16-eclipse-temurin-17 AS build
WORKDIR /workspace

# Dependencies first: this step is reused from cache until pom.xml changes, so editing code does
# not download the dependencies again. The BuildKit cache mount also keeps ~/.m2 between builds.
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline

# Tests are not run here: they need PostgreSQL/Redis/RabbitMQ and run before building (mvn test).
COPY src/main ./src/main
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -Dmaven.test.skip=true package \
 && cp target/*.jar app.jar \
 && java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

# ---------------------------------------------------------------- stage 2: runtime (JRE 17 only)
# Eclipse Temurin: TCK-certified OpenJDK build, official image. JRE (no javac/jlink) on Ubuntu
# Noble (glibc: Netty, used by the Redis and RabbitMQ clients, prefers glibc over Alpine's musl).
FROM eclipse-temurin:17.0.21_9-jre-noble

# Unprivileged user with a fixed numeric id (Kubernetes runAsNonRoot can verify a number).
RUN groupadd --system --gid 10001 wallet \
 && useradd --system --uid 10001 --gid wallet --no-create-home --shell /usr/sbin/nologin wallet

WORKDIR /app
# One layer per Spring Boot layer, least to most frequently changed: a code change rebuilds and
# pushes only the last (small) layer. Files stay owned by root: the app cannot modify its own code.
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./

USER 10001:10001

# JVM settings for a container (container awareness itself is on by default since JDK 10):
#  -XX:MaxRAMPercentage=75     heap = 75% of the CONTAINER memory limit (not of the host's RAM);
#                              the rest is metaspace, thread stacks, direct buffers (Netty), code cache.
#  -XX:+ExitOnOutOfMemoryError on OOM exit at once so Docker restarts a clean process, instead of
#                              a half-working JVM that keeps answering health checks.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

EXPOSE 8080

# Readiness = DB + Redis reachable (see management.* in application.yml). curl ships with the image.
HEALTHCHECK --interval=10s --timeout=3s --start-period=60s --retries=3 \
  CMD curl -fsS http://127.0.0.1:8080/actuator/health/readiness > /dev/null || exit 1

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
