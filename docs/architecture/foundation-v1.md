# FINWATCH Foundation v1

## Scope

FINWATCH is a modular monolith: one Spring Boot backend, one React/TypeScript
frontend, and a MySQL database. Module boundaries and dependency direction
remain explicit so a module can be extracted later when operational evidence
justifies it. Identity and personal-tenant bootstrapping are implemented, and
the first manually managed financial-account workflows are now available.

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
- `account`: manually registered financial account metadata, tenant ownership,
  tracking controls, and controlled archival. No bank or mobile-money
  connection is implied or provided.
- `ledger`: tenant-scoped ledger accounts, categories, transaction headers,
  journal entries, and append-only ledger audit events. Transaction posting
  and reversal APIs remain a later stage.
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

- Spring Security is the API security boundary. Health, API documentation, and
  the explicitly public identity actions are accessible without a session.
  Other `/api/v1/**` endpoints require an authenticated principal; unimplemented
  business endpoints remain denied.
- Browser authentication uses server-side Spring Security sessions in
  HttpOnly, SameSite=Lax cookies. Mutating requests require a CSRF token from
  `GET /api/v1/auth/csrf`. Production cookies default to Secure; local Compose
  can override this for plain HTTP development.
- Passwords use BCrypt. Verification and password-recovery tokens are generated
  with secure randomness and stored only as SHA-256 hashes with expirations and
  single-use consumption. Email delivery uses an optional SMTP adapter; those
  workflows return service-unavailable until SMTP is explicitly configured.
- Public registration uses a generic response for duplicate addresses. Password
  reset increments a persisted credential version; authenticated requests compare
  the session's version with the user's current version and reject stale sessions.
- Authentication establishes a principal. Application use cases separately
  enforce role, resource ownership, tenant membership, and consent checks.
- Tenant context is derived from authenticated membership, never trusted solely
  from a caller-supplied tenant identifier. Tenant-scoped queries and database
  constraints prevent cross-tenant references.
- Financial-account routes take tenant context only from the authenticated
  `FinwatchUserPrincipal`. Account reads and updates are scoped by both account
  ID and tenant ID; an account in another tenant is reported as not found.
- Financial accounts have an optional ASSET/LIABILITY class (existing account
  clients default to ASSET). Each insert receives exactly one tenant-linked
  ledger account. Tenant/account composite keys constrain ledger references.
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

Relationships:

```text
user ── tenant_membership ── tenant
                         └── membership_role

user ── email_verification_token
user ── password_reset_token

tenant ── financial_account
                    └── ledger_account ── ledger_entry ── financial_transaction
                                                         └── reversal_of

tenant ── transaction_category ── financial_transaction
tenant ── ledger_audit_event

user / tenant ── consent_record ── provider_connection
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
- Each new user receives a personal tenant and an OWNER membership. The
  authenticated principal carries that tenant ID; account use cases derive
  ownership from this principal rather than accept an arbitrary tenant or user
  ID from request data.
- `financial_accounts` references `tenants` and stores type, provider label,
  currency, `DECIMAL(24,8)` projected balance, status, tracking inclusion,
  ASSET/LIABILITY class, and timestamps. Account names are not unique.
  Deactivation and tracking exclusion update metadata only. Removal is a soft
  archive, allowed only at zero balance; the database row remains available for
  retained and future-linked history.
- Account types are BANK, MOBILE_MONEY, CASH_WALLET, SAVINGS, INVESTMENT, and
  CRYPTOCURRENCY. Account registration is manual; no provider connection is
  created by account CRUD.
- V5 creates one `ledger_account` per financial account and supports system
  accounts for opening equity, income, expenses, clearing, and balance
  adjustments. System rows use a null ASSET/LIABILITY class and an explicit
  system-account code.
- Existing V4 balances are preserved as-is and migrated to balanced
  `OPENING_BALANCE` journals. Existing account types are classified ASSET;
  negative balances become credit-side opening entries. The
  `v_ledger_balance_reconciliation` view compares posted-ledger balances with
  the financial-account balance projection.
- V5 database triggers require draft-to-posted journals to balance with at
  least two entries in one currency, prevent changes to posted transactions and
  entries, and make ledger audit events append-only. Opening-balance entries
  and account projections are written in one transaction for newly created
  accounts.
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
  MySQL through Testcontainers, including a populated V1–V4-to-V5 upgrade.
- Ledger domain tests cover normal-side balance effects, positive monetary
  amounts, equal debit/credit totals, and cross-currency rejection. Database
  tests cover opening-balance preservation, tenant-scoped constraints, and
  append-only audit/posted-entry behavior. Transaction posting and reversal
  workflow tests remain for the later API stage.
- Security tests cover authentication, role checks, ownership, tenant
  isolation, and consent requirements.
- Frontend tests cover shared UI/API behavior and critical flows.
- Docker-dependent tests are explicitly skipped when Docker is unavailable;
  a skipped test is not a passing integration verification.

Identity, account management, and the ledger foundation are implemented.
Normal transaction creation/posting/reversal APIs, profile image handling,
notification preferences, and database-backed dashboard analytics remain
unimplemented.

## Docker, secrets, and recovery

Docker Compose provides local MySQL, backend, and frontend services with
health/readiness dependencies. Local environment values are kept in an
untracked `.env`; `.env.example` contains variable names without secret values.
Production secrets belong in a managed secret store, not Compose files or
container images.

V5 uses MySQL triggers for ledger invariants. Testcontainers starts MySQL with
`--log-bin-trust-function-creators=1` because the default test user cannot
create triggers while binary logging is enabled. Production database operators
must enable `log_bin_trust_function_creators` under controlled migration
privileges before applying V5; keep binary logging enabled and restrict trigger
DDL to the migration role.

Backups must include the MySQL data and migration/version metadata, be
encrypted in transit and at rest, have access controls and retention policies,
and be periodically restore-tested. A backup is not considered verified until
a restoration has been exercised. Provider tokens and unnecessary identity
data should be excluded or handled under their own retention policy.

## Milestones

1. **Foundation:** backend/frontend build scaffolds, datasource configuration,
   Flyway bootstrap, Compose services, and initial tests.
2. **Identity and tenant security:** password registration/login/logout,
   verification and recovery workflows, session/CSRF security, and personal
   tenant memberships. Authenticated frontend flows and broader role/tenant
   administration are follow-on work.
3. **Financial accounts:** per-tenant manual account CRUD, tracking/exclusion
   controls, ownership enforcement, and controlled archival. Implemented with
   MySQL migration V4 and Testcontainers isolation tests.
4. **Ledger foundation:** tenant-linked ledger accounts, V5 populated-data
   migration, accounting domain rules, append-only audit, and balance
   reconciliation. Implemented; transaction workflows remain next.
5. **Financial transactions:** decimal-safe posting, immutability, reversals,
   idempotency, and transaction API.
6. **Consent and provider boundary:** consent lifecycle and provider-neutral
   contracts; live integrations require separate authorization and review.
7. **Product capabilities:** database-backed dashboard, profile/settings,
   analytics, notifications, financial advisory, and enterprise workflows.

Milestones are implemented and tested one at a time. Do not advance to the next
milestone without reporting the current files, decisions, commands, and test
results.
