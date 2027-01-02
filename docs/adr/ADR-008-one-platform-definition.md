# ADR-008: One Platform Definition and Images Identified by Their Source

| Property | Value |
|---|---|
| Status | Accepted |
| Date | 2027-01-02 |
| Related issue | STF-47 |
| Decision scope | Infrastructure and releases |

## 1. Context

The first QA account was lost with its state and its data.
Its Terraform was written to preserve that deployment: it had
fixed identifiers, supported four services and needed three
database scripts. Production had a copy of the older part.

A new account needs a deployment from zero with few commands.
Later deployments must change only what was edited.

## 2. Decision

- One module describes the whole platform. Each environment
  has a settings file, a backend and a state.
- One map describes the services. Everything that belongs to
  a service comes from its entry.
- The images are an input of Terraform. Without them it
  creates only the base, so no apply needs `-target`.
- The tag of an image is a hash of the files that affect it.
  A service that did not change keeps its image and digest.
- The publication sends the exact bytes that CI tested,
  through the ECR API. Production copies them from QA.
- Kafka, RabbitMQ and Mailpit run on the existing server with
  Docker Compose.
- A guard reads each plan and rejects a loss of data.

## 3. Considered Alternatives

- A module for each environment would repeat the definition
  and let both drift apart.
- A tag for each run would publish and restart all services
  in every deployment.
- `docker push` can change the digest of an image, because it
  depends on how Docker stores it. It also needs Docker on
  the computer that publishes.
- Amazon MSK and Amazon MQ would add their own daily cost to
  the limited budget of the lab. The server already exists.
- One database server for all the services would be cheaper,
  but every service owns its database server by design.

## 4. Consequences

- Production keeps its network, address and server. Only
  their addresses in the state change.
- The first publication of a source decides its image. A new
  build of the same source is never published, so new system
  packages need a change of the packaging revision.
- The brokers depend on one server. The outbox keeps the
  events while it is stopped.
- This replaces the module layout and the import rules of
  ADR-005, and the tag format and the publishing tool of
  ADR-004.
