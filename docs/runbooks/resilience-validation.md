# StockFlow Resilience Validation Runbook

| Property | Value |
|---|---|
| Related issue | STF-29 |
| Scope | Local backend validation |
| Required environment | Java 21 and Docker |

## 1. Purpose

This runbook provides reproducible instructions
for validating StockFlow architecture, synchronous
communication resilience and inventory consistency.

No AWS credentials or deployed environments are required.

## 2. Prerequisites

- Java 21.
- Git.
- Running Docker engine.
- StockFlow repository.
- Internet connectivity when dependencies or
  container images must be downloaded.

The Gradle Wrapper is provided by each microservice.

Testcontainers manages the isolated PostgreSQL database.

## 3. Verify Docker

```powershell
docker info --format '{{.ServerVersion}}'
```

The command must return a Docker server version.

The regular StockFlow Docker Compose stack
does not need to be running.

## 4. Architecture Validation

From the repository root:

```powershell
Set-Location services/product-catalog
.\gradlew.bat test --tests "*ArchitectureTest"

Set-Location ../inventory-management
.\gradlew.bat test --tests "*ArchitectureTest"

Set-Location ../..
```

Expected result:

- Four architecture tests.
- No architecture violations.
- Successful Gradle execution.

## 5. Circuit Breaker Configuration Tests

```powershell
Set-Location services/inventory-management

.\gradlew.bat test --tests "*CatalogResilienceConfigurationTest"
```

Expected result:

- Seven successful tests.
- No failures.

The tests validate successful calls, ignored errors,
circuit opening, rejected calls and recovery states.

Some state transitions are triggered manually
to isolate configuration behavior.

## 6. Integration Validation

From the Inventory Management directory:

```powershell
.\gradlew.bat test --tests "*InventoryIntegrationTest"
```

The integration suite uses a real gRPC client,
a controlled gRPC server and PostgreSQL Testcontainers.

### 6.1. Deadline Validation

Test:

shouldHandleRealGrpcDeadlineWithoutPersistingMovement

Expected behavior:

- The downstream server does not return a response.
- The configured gRPC deadline expires.
- HTTP 503 is returned.
- The failure is recorded.
- No new inventory movement is persisted.

### 6.2. Business Error Classification

Test:

shouldNotOpenCircuitForMissingProducts

Expected behavior:

- Five missing product requests return HTTP 404.
- No circuit breaker failures are recorded.
- The circuit remains closed.
- A subsequent valid request succeeds.

### 6.3. Circuit Opening and Recovery

Test:

shouldOpenCircuitPreserveInventoryAndRecover

Expected behavior:

| Stage | Inventory quantity |
|---|---:|
| Initial successful movement | 100 |
| Four dependency failures | 100 |
| Open circuit rejection | 100 |
| Existing movement replay | 100 |
| Successful recovery movement | 150 |
| Successful withdrawal | 140 |

The circuit transitions from CLOSED to OPEN,
then to HALF_OPEN and finally to CLOSED.

The integration test uses a five-second open-state
duration instead of the normal ten-second default.

The final movement history contains three committed
stock movements.

## 7. Execute Complete Backend Validation

From the Inventory Management directory:

```powershell
Set-Location ../product-catalog
.\gradlew.bat clean build

Set-Location ../inventory-management
.\gradlew.bat clean build
```

Observed baseline on December 7, 2026:

- Product Catalog: 16 passing tests.
- Inventory Management: 32 passing tests.
- Total: 48 passing tests.
- Failures: 0.
- Errors: 0.
- Skipped: 0.

Future test counts may increase as the project evolves.

## 8. Test Reports

From the corresponding service directory:

```powershell
Start-Process .\build\reports\tests\test\index.html
```

Machine-readable results are available under:

`build/test-results/test/`

## 9. Build Artifacts

The executable Spring Boot artifacts are generated at:

- services/product-catalog/build/libs/product-catalog.jar
- services/inventory-management/build/libs/inventory-management.jar

Plain JAR artifacts are not the executable
Spring Boot deployment artifacts.

## 10. Troubleshooting

### Docker Unavailable

Start Docker Desktop and verify the Docker engine.

### Dependency Download Failure

Verify internet connectivity and access to
the configured Maven repositories.

### Integration Test Failure

Inspect the Gradle test report and application logs.

Verify that the expected failure scenario was executed.

Do not disable tests to obtain a successful build.

### Circuit Breaker State Interference

Verify that integration tests reset circuit breaker
state before each scenario.

### Unexpected Deadline Failure

Review the configured deadline, test server behavior
and local resource availability.

## 11. Safety and Scope

The validation procedures use isolated test data.

Do not intentionally stop shared QA or Production
services when executing this local runbook.

Operational failure testing requires an approved
environment and a controlled validation procedure.
