# Multi-stage build for Render / containerized deployment (Java 21 + Spring Boot 3.5)

FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /workspace

# Copy Maven wrapper and project descriptor first for layer caching
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw

# Copy application source and build executable fat JAR
COPY src src
RUN ./mvnw -B -DskipTests clean package

FROM eclipse-temurin:21-jre-jammy AS runtime
WORKDIR /app

# Create non-root user and writable logs directory (used by non-prod Logback profiles)
RUN addgroup --system appgroup && adduser --system --ingroup appgroup appuser \
    && mkdir -p /app/logs \
    && chown -R appuser:appgroup /app

COPY --from=build --chown=appuser:appgroup /workspace/target/*.jar /app/app.jar

USER appuser

# Sensible defaults for 512 MB free-tier containers (override via JAVA_OPTS env var)
ENV JAVA_OPTS="-Xmx300m -Xms128m -XX:+UseSerialGC -XX:MaxMetaspaceSize=160m -Djava.awt.headless=true"
ENV PORT=8080

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Dserver.port=${PORT:-8080} -jar /app/app.jar"]
