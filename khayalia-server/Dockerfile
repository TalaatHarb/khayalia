# Headless Khayalia Studio server. Build context must contain the server jar:
#   docker build -f khayalia-server/Dockerfile --build-arg JAR=khayalia-server-<version>.jar -t khayalia-server <dir-with-jar>
# Run (KHAYALIA_API_TOKEN is required, 32+ URL-safe characters):
#   docker run -p 8780:8780 -e KHAYALIA_API_TOKEN=... -v khayalia-data:/data khayalia-server
FROM eclipse-temurin:25-jre

ARG JAR=khayalia-server.jar
ARG VERSION=dev
ARG REVISION=unknown

LABEL org.opencontainers.image.title="Khayalia Studio server" \
      org.opencontainers.image.description="Headless Khayalia Studio REST server (H2 by default, PostgreSQL via SPRING_PROFILES_ACTIVE=postgres)" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.revision="${REVISION}"

RUN groupadd --system khayalia && useradd --system --gid khayalia --home-dir /data khayalia \
    && mkdir -p /data /app && chown khayalia:khayalia /data

COPY --chown=root:root ${JAR} /app/khayalia-server.jar

# Inside a container the loopback default would be unreachable; publish the port deliberately
# and put TLS in front of it for anything beyond a trusted network.
ENV SERVER_ADDRESS=0.0.0.0 \
    KHAYALIA_DATA_DIR=/data \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"

USER khayalia
WORKDIR /data
VOLUME ["/data"]
EXPOSE 8780

ENTRYPOINT ["java", "-jar", "/app/khayalia-server.jar"]
