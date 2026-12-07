# ADR-002: Protect Synchronous Communication with Resilience4j

| Property | Value |
|---|---|
| Status | Accepted |
| Date | 2026-12-07 |
| Related issue | STF-29 |
| Decision scope | Synchronous microservice communication |

## 1. Context

Inventory Management depends on Product Catalog
to validate products before registering new
inventory movements.

The existing gRPC client already supports authenticated
communication and configurable request deadlines.

However, repeated downstream failures can cause
unnecessary communication attempts and additional
pressure on an unavailable dependency.

The system requires predictable failure behavior
while preserving existing inventory consistency rules.

## 2. Decision

StockFlow adopts the Resilience4j Circuit Breaker
pattern for synchronous product validation.

The circuit breaker is implemented programmatically
inside the outbound gRPC adapter.

The domain and application layers remain independent
of the resilience library.

The existing gRPC contract and configurable deadline
are preserved.

Automatic gRPC retry and hedging mechanisms
are explicitly disabled.

No application-level retry mechanism is introduced.

Existing HTTP 503 and CATALOG_UNAVAILABLE responses
are preserved for dependency availability failures.

New movements are rejected when mandatory product
validation cannot be completed.

## 3. Considered Alternatives

### 3.1. Deadlines Only

Use the existing gRPC deadline without a circuit breaker.

Advantages:

- Minimal implementation complexity.
- Bounded individual request waiting time.

Disadvantages:

- Requests continue reaching unavailable dependencies.
- No controlled recovery state.
- No failure-rate-based rejection mechanism.

### 3.2. Automatic Retries

Repeat failed downstream requests automatically.

Advantages:

- May recover from temporary communication failures.

Disadvantages:

- Can increase downstream pressure.
- Requires careful retry budgets and error classification.
- May complicate predictable request duration.
- Unsafe when applied indiscriminately to write operations.

Automatic retries are not selected for the current scope.

### 3.3. Resilience4j Circuit Breaker

Protect product validation calls using a
configurable circuit breaker.

Advantages:

- Controlled failure detection.
- Rejection without downstream invocation.
- Limited recovery requests.
- Explicit failure classification.
- Integration within the existing adapter architecture.

Disadvantages:

- Additional configuration and testing requirements.
- Circuit state is local to each application instance.
- Requests can be temporarily rejected even after
  the dependency has recovered.

This alternative is selected.

## 4. Configuration Decision

The initial policy uses:

- A count-based window of 10 calls.
- A minimum of five recorded calls.
- A failure threshold of 50 percent.
- An open-state duration of 10 seconds.
- Two permitted half-open calls.
- A gRPC deadline of 2000 milliseconds.

Business and authorization errors are excluded
from circuit breaker statistics.

These values are initial engineering defaults
and require subsequent performance evaluation.

## 5. Consistency Strategy

Existing movement identifiers are verified before
downstream product validation.

A previously committed movement can be replayed
without repeating its business effects.

For new movements, successful product validation
is required before entering the write transaction.

Inventory state and movement history are persisted
within the same PostgreSQL transaction.

The circuit breaker does not replace transactional
consistency or idempotency mechanisms.

## 6. Consequences

### Positive Consequences

- Predictable dependency failure handling.
- Reduced calls to repeatedly failing dependencies.
- Configurable communication behavior.
- Preserved service and domain independence.
- Preserved existing REST and gRPC contracts.
- Controlled recovery after dependency restoration.

### Trade-offs

- Temporary operation rejection while the circuit is open.
- Independent state across service replicas.
- Additional monitoring requirements.
- No guarantee of distributed transactional atomicity.
- No dedicated concurrency limit for downstream calls.

## 7. Validation

The implementation is supported by:

- Architecture boundary tests.
- Circuit breaker configuration tests.
- Real gRPC deadline validation.
- Circuit opening and recovery integration tests.
- PostgreSQL inventory consistency tests.

Local builds completed successfully with
48 passing backend tests and no failures.

## 8. Follow-Up

Future work includes:

- Secure internal gRPC transport.
- ECS-based operational validation.
- Circuit breaker metrics and monitoring.
- Performance-based configuration tuning.
- Downstream concurrency isolation evaluation.
- Event-driven consistency mechanisms where required.
