# FINWATCH Foundation v1

## Scope

FINWATCH starts as a modular monolith: one deployable Spring Boot backend,
one React/TypeScript frontend, and a MySQL database. Module boundaries and
dependency direction are explicit so a module can be extracted later when
operational evidence justifies it. This foundation does not implement business
workflows or connect to real financial providers.

Ghana Card identity verification and financial account discovery are separate
capabilities. Identity verification must not imply that a bank or mobile-money
account was found, linked, or authorized.

## Technology and runtime

- Java 21, Spring Boot, Maven Wrapper
- React, TypeScript, Vite
- MySQL and Flyway migrations
- Spring Security, JUnit 5, Spring Boot tests, and Testcontainers
- OpenAPI documentation via springdoc
- Docker Compose for local development

Secrets and credentials are supplied through untracked local environment
configuration or a managed secret store. No credentials, banking passwords,
or provider tokens are committed to the repository or written to application
logs. Never collect or store a user's bank login credentials.

## Clean architecture and module boundaries

Each backend capability follows inward dependency direction:

1. `api`: thin controllers, validated request DTOs, response DTOs, and API
   documentation. Persistence entities are never API models.
2. `application`: use cases, transaction orchestration, authorization context,
   and ports for dependencies outside the module.
3. `domain`: business rules and financial invariants; no Spring, HTTP, or JPA
   dependencies.
4. `infrastructure`: persistence, external adapters, and implementations of
   application ports.

Dependencies point from API and infrastructure toward application/domain
contracts. Infrastructure implements ports owned by application/domain.
Controllers do not contain business rules. A module uses another module's
published application contract rather than reaching into its repositories.

Planned modules:

- `identity`: authenticated principals and identity verification records;
  Ghana Card verification is distinct from account discovery.
- `enterprise`: tenants, memberships, and tenant-scoped roles.
- `accounts`: financial account metadata and ownership.
- `transactions`: immutable posted ledger transactions, reversals, and
  idempotent posting.
- `consent`: purpose- and scope-bound grants, expiry, and revocation.
- `providers`: provider-neutral ports and future authorized adapters; no live
  or simulated provider integration is included in this foundation.
- `analytics`: read-only transaction/account projections.
- `notifications`: preferences and outbound notification orchestration.
- `advisory`: read-only use cases over approved information.
- `audit`: append-only security and business audit events.

The initial source layout may use top-level capability packages and introduce
the four internal layers as each module is implemented. Avoid empty package
trees and speculative abstractions.

## Security boundaries

- Spring Security is the API security boundary. Only explicitly public health
  and API documentation routes are allowed without an authenticated principal;
  unimplemented business endpoints are denied.
- Authentication establishes a principal. Application use cases separately
  enforce role, resource ownership, tenant membership, and consent checks.
- Tenant context is derived from authenticated membership, never trusted solely
  from a caller-supplied tenant identifier. Tenant-scoped queries and database
  constraints prevent cross-tenant references.
- Identity verification, financial account discovery, and provider
  authorization are separate states and permissions.
- Provider access requires valid consent for the specific purpose and scope.
  Revocation and expiry must be checked before data access or synchronization.
- Secrets are externalized; banking credentials are never stored. Future
  provider tokens require managed storage and least-privilege access.
- Structured logs include correlation context but redact credentials, tokens,
  government identifiers, and unnecessary financial details. Audit events
  are separate, append-only business/security records.

## Financial ledger and data relationships

Planned relationships:

```text
identity_subject ── tenant_membership ── tenant
                         └── membership_role

identity_subject / tenant ── financial_account
                                  └── ledger_entry ── ledger_transaction
                                                          └── reversal_of

identity_subject / tenant ── consent_record ── provider_connection
                                                   └── financial_account (optional)

module actions ── audit_event
```

- Store money using Java `BigDecimal` and MySQL `DECIMAL`; floating-point types
  are prohibited for financial calculations.
- A posted transaction has a header and balanced debit/credit entries. Enforce
  balance and account/currency invariants in the domain and atomically persist
  the posting and audit event.
- Posted transactions and entries are immutable. Corrections are new linked
  reversal transactions, not edits or deletes.
- Enforce idempotency with a scoped idempotency key and a database uniqueness
  constraint so retries cannot post twice.
- Tenant identifiers accompany relevant foreign keys and uniqueness constraints.
  Application tests cover cross-tenant access denial.
- Audit data is append-only, access-restricted, and retained separately from
  ordinary operational logs.
- Flyway is the sole schema versioning mechanism; ORM schema generation is not
  used to mutate production schemas.

## API, validation, and observability

REST endpoints use `/api/v1`. Controllers validate inputs and map DTOs to
application commands. OpenAPI describes public request/response contracts.
Centralized exception handling returns a stable, sanitized error shape and
correlation identifier without SQL details, stack traces, or secrets.

Structured application logs use consistent timestamp, level, service, module,
and correlation fields, with sensitive values redacted. Health checks expose
service readiness without exposing business data.

## Testing

- JUnit 5 unit tests cover domain rules and financial calculations.
- Spring Boot integration tests exercise the application and Flyway against
  MySQL through Testcontainers.
- Transaction tests cover balance, atomic persistence, immutable posting,
  reversals, idempotency, and audit records.
- Security tests cover authentication, role checks, ownership, tenant
  isolation, and consent requirements.
- Frontend tests cover shared UI/API behavior and critical flows.
- Docker-dependent tests are explicitly skipped when Docker is unavailable;
  a skipped test is not a passing integration verification.

## Docker, secrets, and recovery

Docker Compose provides local MySQL, backend, and frontend services with
health/readiness dependencies. Local environment values are kept in an
untracked `.env`; `.env.example` contains variable names without secret values.
Production secrets belong in a managed secret store, not Compose files or
container images.

Backups must include the MySQL data and migration/version metadata, be
encrypted in transit and at rest, have access controls and retention policies,
and be periodically restore-tested. A backup is not considered verified until
a restoration has been exercised. Provider tokens and unnecessary identity
data should be excluded or handled under their own retention policy.

## Milestones

1. **Foundation:** backend/frontend build scaffolds, secure baseline,
   datasource configuration, Flyway bootstrap, Compose development services,
   and initial automated tests.
2. **Identity and tenant security:** authentication, authorization,
   memberships, ownership checks, and tenant isolation.
3. **Financial ledger:** decimal-safe balanced posting, immutability,
   reversals, idempotency, and audit persistence.
4. **Consent and provider boundary:** consent lifecycle and provider-neutral
   contracts; live integrations require separate authorization and review.
5. **Product capabilities:** analytics, notifications, financial advisory, and
   enterprise workflows, prioritized by explicit requirements.

Milestones are implemented and tested one at a time. Do not advance to the next
milestone without reporting the current files, decisions, commands, and test
results.
