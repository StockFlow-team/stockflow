
# ==================================================
# Build stage
# ==================================================

FROM eclipse-temurin:21-jdk-jammy AS build

WORKDIR /workspace

COPY contracts/proto/catalog/v1/ \
    contracts/proto/catalog/v1/

WORKDIR /workspace/services/product-catalog

COPY services/product-catalog/gradlew ./gradlew
COPY services/product-catalog/gradle/ ./gradle/

COPY services/product-catalog/settings.gradle.kts ./
COPY services/product-catalog/build.gradle.kts ./

COPY services/product-catalog/src/main/ ./src/main/

RUN sed -i 's/\r$//' gradlew \
    && sh ./gradlew --no-daemon bootJar

# ==================================================
# Runtime stage
# ==================================================

FROM eclipse-temurin:21-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY --from=build \
    /workspace/services/product-catalog/build/libs/product-catalog.jar \
    /app/product-catalog.jar

USER 10001:10001

EXPOSE 8081 9091

ENTRYPOINT ["java", "-jar", "/app/product-catalog.jar"]
