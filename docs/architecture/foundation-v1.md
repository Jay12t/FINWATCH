# FINWATCH Foundation v1

This document records the decisions behind the foundation, including parts that are planned and not
built. For a shorter description of what exists today, see [System design](system-design.md),
[Database architecture](database-architecture.md) and [Security architecture](security-architecture.md).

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

Modules. `identity`, `country`, `account`, `ledger` and `consent` exist, together with `savings`, `dashboard`
and `activity`, which were added later. `providers` holds interfaces and no provider. `enterprise`,
`analytics`, `notifications`, `advisory` and `audit` are planned and have no code; memberships and ledger audit events currently live
in `identity` and `ledger`:

- `identity`: authenticated principals and identity verification records;
  Ghana Card verification is distinct from account discovery.
- `country`: the country registry (codes, currency, selectable countries, and
  which identity documents and providers are enabled). Country rules are data
  here, never code elsewhere. See `global-integrations.md`.
- `enterprise`: tenants, memberships, and tenant-scoped roles.
- `account`: manually registered financial account metadata, tenant ownership,
  tracking controls, and controlled archival. No bank or mobile-money
  connection is implied or provided.
- `ledger`: tenant-scoped ledger accounts, categories, transaction headers,
  journal entries, and append-only ledger audit events. Records income and
  expenses, lists history, and reverses posted transactions.
- `consent`: purpose- and scope-bound grants, expiry, revocation, and the check
  that authorizes one provider operation. It does not depend on `providers`.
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
- Logs are structured and must never contain credentials, tokens, government
  identifiers, or unnecessary financial details. Ledger audit events are
  separate, append-only records. Correlation identifiers are planned.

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

tenant_membership ── consent ── consent_scope
                         ├── consent_event
                         └── integration_provider

Planned, with no tables yet:
consent ── provider_connection
                                                   └── financial_account (optional)
```

- Store money using Java `BigDecimal` and MySQL `DECIMAL`; floating-point types
  are prohibited for financial calculations.
- A posted transaction has a header and balanced debit/credit entries. Enforce
  balance and account/currency invariants in the domain and atomically persist
  the posting and audit event.
- Posted transactions and entries are immutable. Corrections are new linked
  reversal transactions, not edits or deletes.
- Enforce idempotency with a scoped idempotency key and a database uniqueness
  constraint so retries cannot post twice. Clients send an `Idempotency-Key`
  header; reusing a key with different details returns 409.
- Posting locks the financial account row, then writes the journal, the balance
  projection, and the audit event in one database transaction. Income debits the
  account and credits the `INCOME` system account; an expense debits `EXPENSE`
  and credits the account. This holds for asset and liability accounts.
- Only income and expenses can be reversed, once each. Balances may go negative.
- Each savings goal has its own ASSET ledger account, created by a V7 trigger. A
  contribution is a TRANSFER that debits the goal and credits the funding
  account; a withdrawal is the opposite TRANSFER. The saved amount is always
  derived from posted entries and never stored, so total wealth is unchanged and
  nothing counts as income or an expense.
- Savings movements lock the account, then the goal. Neither side may be
  overdrawn. A goal's currency is fixed. It can be completed only when the target
  is reached and cancelled only when empty.
- The dashboard module only reads. It totals posted ledger entries in SQL and reuses
  the account and savings services. Income and expenses count only those two
  transaction types on tracked accounts, so transfers never appear in them. A
  reversed transaction counts in no period. Balances and savings are taken at the
  end of the period, with money owed as a negative. Currencies are never combined.
- Archiving an account takes it out of lists and balances. Its past income and expenses
  still count if it was tracked. Accounts archived before this rule had their tracking
  switched off, so they stay out until they are restored.
- What counts as income or an expense is defined once, in `CountedFlowsSql`. The dashboard,
  the reports and the tracked transaction list all use it.
- The analytics module only reads. In a report, an account's opening balance and all its
  movements always add up to its closing balance. A transaction reversed later is left out of
  income and expenses, and shown as its own movement so that the balance is still explained.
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
  archive at any balance, undone by `POST /accounts/{id}/restore`; the row, balance
  and history are kept.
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

- `POST /auth/account-deletion` is the one exception to append-only records. After a
  password check it erases the caller’s personal workspace in one transaction. The V10
  triggers allow those deletes only for the tenant named in the connection’s
  `@finwatch_erasing_tenant`, which is cleared straight afterwards. The optional survey
  is stored without a user, tenant or time of day. Backups made earlier still hold the
  data until they expire.
- New tables that refer to a tenant or user must be added to `JdbcAccountEraser`;
  `AccountDeletionIntegrationTest` fails until they are.

- `POST /transfers` moves money between two active asset accounts of one tenant in one
  currency: it debits the destination and credits the source in one TRANSFER journal. Both
  account rows are locked in ID order, so opposite transfers cannot deadlock. Savings
  movements are TRANSFER postings too, but `/transfers` lists only those with a financial
  account on both sides. `/transactions` shows a transfer once for each account.
- A posted transfer is undone with a transfer in the opposite direction, not a reversal.

- `/reports` calculates report figures on the server. The Reports and Insights pages still read
  `/dashboard` for several periods, until they are moved over. Insights state only what the
  records show, and compare with "usual" only after three full months of records.

## API, validation, and observability

REST endpoints use `/api/v1`. Controllers validate inputs and map DTOs to
application commands. OpenAPI describes public request/response contracts.
Errors use the problem-details shape without SQL details, stack traces, or
secrets. Correlation identifiers are planned and not built.

Application logs are written to the console as structured JSON. Health checks expose
service readiness without exposing business data.

## Testing

- JUnit 5 unit tests cover domain rules and financial calculations.
- Spring Boot integration tests exercise the application and Flyway against
  MySQL through Testcontainers, including a populated V1–V4-to-V5 upgrade.
- Ledger domain tests cover normal-side balance effects, positive monetary
  amounts, equal debit/credit totals, and cross-currency rejection. Database
  tests cover opening-balance preservation, tenant-scoped constraints, and
  append-only audit/posted-entry behavior. Transaction tests cover posting,
  reversal, idempotent and concurrent submissions, rollback, and tenant isolation.
- Security tests cover authentication, ownership, and tenant isolation, and consent. Role tests will come with that feature.
- Frontend tests cover shared UI/API behavior and critical flows.
- Docker-dependent tests are explicitly skipped when Docker is unavailable;
  a skipped test is not a passing integration verification.

Identity, account management, the ledger foundation, income/expense
transactions, savings goals, and the overview dashboard are implemented. Transfers between accounts are implemented; profile image handling,
and notification preferences remain unimplemented.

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
   reconciliation. Implemented.
5. **Financial transactions:** decimal-safe posting, immutability, reversals,
   idempotency, and transaction API. Implemented for income and expenses,
   and for transfers between two asset accounts in one currency. Adjustments remain.
6. **Consent and provider boundary:** consent lifecycle and provider-neutral
   contracts; live integrations require separate authorization and review.
   The country registry (V8), the consent lifecycle (V11), the authorization check
   and the provider interfaces are implemented. No provider is connected; the rest
   is designed in `global-integrations.md`.
7. **Product capabilities:** database-backed dashboard, profile/settings,
   analytics, notifications, financial advisory, and enterprise workflows.

Milestones are implemented and tested one at a time. Do not advance to the next
milestone without reporting the current files, decisions, commands, and test
results.
