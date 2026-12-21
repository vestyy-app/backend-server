FROM eclipse-temurin:25-jre

# Pin both the release and checksum; no agent is downloaded at application startup.
ADD --checksum=sha256:da44154cea128257779c8a782b9651fd7c0c6aa177cd3810f9a867ac8509555d \
    https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.34.0/opentelemetry-javaagent.jar \
    /opt/otel/opentelemetry-javaagent.jar
RUN chmod 0755 /opt/otel && chmod 0444 /opt/otel/opentelemetry-javaagent.jar

ARG APP_VERSION=unknown
ENV APP_VERSION=${APP_VERSION}
ENV TZ=UTC
ENV JAVA_TOOL_OPTIONS="-Duser.timezone=UTC"
# The agent records all three signals; infrastructure supplies the Alloy endpoint.
ENV OTEL_SDK_DISABLED=false
ENV OTEL_TRACES_EXPORTER=otlp
ENV OTEL_METRICS_EXPORTER=otlp
ENV OTEL_LOGS_EXPORTER=otlp
ENV OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf
ENV OTEL_SERVICE_NAME=vestyy-backend

WORKDIR /app
COPY build/libs/*.jar app.jar

USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-javaagent:/opt/otel/opentelemetry-javaagent.jar", "-jar", "/app/app.jar"]
