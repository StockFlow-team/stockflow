
# Build stage
FROM eclipse-temurin:21-jdk-jammy AS build

WORKDIR /workspace

COPY contracts/proto/catalog/v1/ \
    contracts/proto/catalog/v1/

WORKDIR /workspace/services/inventory-management

COPY services/inventory-management/gradlew ./gradlew
COPY services/inventory-management/gradle/ ./gradle/

COPY services/inventory-management/settings.gradle.kts ./
COPY services/inventory-management/build.gradle.kts ./

COPY services/inventory-management/src/main/ ./src/main/

RUN sh ./gradlew --no-daemon bootJar \
    && mkdir -p /artifact \
    && cp $(find build/libs -maxdepth 1 -name '*.jar' ! -name '*-plain.jar') \
       /artifact/inventory-management.jar

# Runtime stage
FROM eclipse-temurin:21-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY --from=build \
    /artifact/inventory-management.jar \
    /app/inventory-management.jar

USER 10001:10001

EXPOSE 8082

ENTRYPOINT ["java", "-jar", "/app/inventory-management.jar"]
