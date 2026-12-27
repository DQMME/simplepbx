FROM node:24-alpine AS frontend-builder

WORKDIR /build/frontend
COPY frontend/package*.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM eclipse-temurin:21-jdk AS backend-builder

WORKDIR /build/backend
COPY backend/gradle ./gradle
COPY backend/gradlew backend/build.gradle.kts backend/settings.gradle.kts backend/gradle.properties ./
RUN chmod +x ./gradlew \
    && mkdir -p src/main/kotlin \
    && printf 'package dev.simplepbx\nimport kotlinx.serialization.Serializable\n@Serializable\ninternal data class Warmup(val ok: Boolean = true)\n' > src/main/kotlin/Warmup.kt \
    && for attempt in 1 2 3; do \
         ./gradlew --no-daemon --max-workers=2 buildFatJar && break; \
         if [ "$attempt" -eq 3 ]; then exit 1; fi; \
         echo "Gradle dependency warm-up attempt $attempt failed; retrying in $((attempt * 15))s..."; \
         sleep $((attempt * 15)); \
       done \
    && rm -rf src build .gradle .kotlin

COPY backend/src ./src
COPY --from=frontend-builder /build/frontend/dist ./src/main/resources/static
RUN ./gradlew --no-daemon --offline buildFatJar

FROM eclipse-temurin:21-jre-alpine AS runtime

# Match the asterisk group GID from docker/asterisk (Alpine 3.25: gid=101).
ARG ASTERISK_GID=101
ARG SIMPLEPBX_UID=1000

RUN apk add --no-cache \
    ffmpeg \
    tzdata \
    wget \
    ca-certificates

RUN addgroup -g "${ASTERISK_GID}" -S asterisk \
    && adduser -u "${SIMPLEPBX_UID}" -G asterisk -h /app -s /sbin/nologin -D simplepbx

RUN mkdir -p \
        /app \
        /data \
        /etc/asterisk/simplepbx \
        /etc/asterisk/keys \
        /var/lib/simplepbx-acme \
        /var/lib/asterisk/sounds/custom \
        /var/lib/asterisk/moh \
        /var/spool/asterisk/voicemail \
    && chown -R simplepbx:asterisk /app /data \
        /etc/asterisk/simplepbx \
        /etc/asterisk/keys \
        /var/lib/simplepbx-acme \
        /var/lib/asterisk/sounds/custom \
        /var/lib/asterisk/moh \
        /var/spool/asterisk/voicemail \
    && chmod 2770 /data /var/lib/simplepbx-acme

WORKDIR /app
COPY --from=backend-builder --chown=root:asterisk /build/backend/build/libs/*-all.jar /app/simplepbx.jar
RUN chmod 440 /app/simplepbx.jar

ENV HOME=/app
USER simplepbx

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=3 \
    CMD wget -qO- http://127.0.0.1:8080/api/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/simplepbx.jar"]
