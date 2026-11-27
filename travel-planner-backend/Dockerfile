# ── Build stage ───────────────────────────────────────────────────────────────
# Tests are not run here: they start an embedded PostgreSQL and belong in CI (`mvn verify`).
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# .mvn/ holds the project-local settings (dependencies come from Maven Central)
COPY .mvn .mvn
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package \
    && mv target/travel-planner-backend-*.jar /build/app.jar

# ── Runtime stage ─────────────────────────────────────────────────────────────
FROM eclipse-temurin:21-jre
WORKDIR /app

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 --no-create-home travelplanner

COPY --from=build /build/app.jar app.jar
USER travelplanner

# Same port as the Python backend. Everything else is configured with the same environment
# variables (see .env.example).
ENV PORT=8000 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -Duser.timezone=UTC"
EXPOSE 8000

# The start period covers Hibernate start-up and the database connection
HEALTHCHECK --interval=30s --timeout=3s --start-period=60s --retries=3 \
    CMD curl -fsS "http://localhost:${PORT}/health" || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
