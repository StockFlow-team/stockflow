FROM eclipse-temurin:21-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY services/replenishment-management/build/libs/replenishment-management.jar /app/application.jar

USER 10001:10001
EXPOSE 8088
ENTRYPOINT ["java", "-jar", "/app/application.jar"]
