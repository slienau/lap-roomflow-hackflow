# syntax=docker/dockerfile:1

# --- Build stage: JDK 21 + Maven wrapper -------------------------------------
FROM eclipse-temurin:21.0.13_9-jdk AS build
WORKDIR /workspace

# Wrapper and pom first: the dependency layer stays cached until pom.xml changes.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN ./mvnw -B -q dependency:go-offline

# Sources last: a code change rebuilds only from here. Tests run in CI, not here.
COPY src/ src/
RUN ./mvnw -B -q package -DskipTests && cp target/*.jar app.jar

# --- Runtime stage: slim JRE 21, non-root -------------------------------------
FROM eclipse-temurin:21.0.13_9-jre-alpine
RUN addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY --from=build /workspace/app.jar app.jar
USER app
EXPOSE 8080
# busybox wget ships with the Alpine base image.
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=5 \
  CMD wget -qO- http://localhost:8080/actuator/health > /dev/null || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
