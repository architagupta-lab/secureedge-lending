# ---------- build ----------------------------------------------------------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY config ./config
COPY src ./src
RUN mvn -B -q package -DskipTests \
 && java -Djarmode=tools -jar target/secureedge-lending-*.jar extract --layers --launcher --destination /app

# ---------- runtime (Blueprint 14.4: temurin 21 JRE, non-root) ------------
FROM eclipse-temurin:21-jre
RUN apt-get update && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system app && useradd --system --gid app --home /app app
WORKDIR /app
# Layers ordered from least to most frequently changing for fast rebuilds.
COPY --from=build /app/dependencies/ ./
COPY --from=build /app/spring-boot-loader/ ./
COPY --from=build /app/snapshot-dependencies/ ./
COPY --from=build /app/application/ ./
# Encrypted document store (mounted as a volume in production; created here so the
# non-root user owns it - Docker copies this ownership into a new named volume).
RUN mkdir -p /var/lib/secureedge/documents && chown -R app:app /var/lib/secureedge
USER app
ENV TZ=UTC \
    DOCUMENT_STORAGE_DIR=/var/lib/secureedge/documents \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=5 \
  CMD curl -fs http://localhost:${MANAGEMENT_SERVER_PORT:-8080}/actuator/health/readiness || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
