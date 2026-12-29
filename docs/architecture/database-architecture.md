# Database architecture

MySQL 8.4. Flyway migrations in `backend/src/main/resources/db/migration` are the only way the
structure changes. They run when the backend starts. Queries are written in SQL through Spring JDBC.

## Relationships

```mermaid
erDiagram
    tenants ||--o{ tenant_memberships : has
    users ||--o{ tenant_memberships : joins
    countries |o--o{ users : "residence"
    tenants ||--o{ financial_accounts : owns
    tenants ||--o{ savings_goals : owns
    financial_accounts ||--o{ savings_goals : funds
    financial_accounts |o--|| ledger_accounts : "mirrored by"
    savings_goals |o--|| ledger_accounts : "mirrored by"
    ledger_accounts ||--o{ ledger_entries : records
    financial_transactions ||--o{ ledger_entries : contains
    transaction_categories |o--o{ financial_transactions : labels
    financial_transactions |o--o| financial_transactions : reverses
    financial_transactions |o--o{ ledger_audit_events : logs
    tenant_memberships ||--o{ consents : gives
    integration_providers ||--o{ consents : "used under"
    consents ||--|{ consent_scopes : allows
    consents ||--|{ consent_events : records
```

A `ledger_accounts` row belongs to a financial account, a savings goal, or neither when it is a
system account such as `INCOME`.

## Tables

| Table | Holds |
|---|---|
| `tenants`, `tenant_memberships` | Workspaces and who belongs to them. Each person gets one personal workspace as its owner |
| `users` | Email, name, password hash, date of birth, country, accepted policy versions |
| `email_verification_codes` | Hashed six-digit codes, their expiry and wrong attempts |
| `email_verification_tokens` | Hashed link tokens from the first verification method. No new ones are made |
| `password_reset_tokens` | Hashed, single-use recovery tokens |
| `passkeys` | One passkey: owner, public key, use counter, name and last use |
| `user_security_questions` | One optional question per person, with a hashed answer |
| `financial_accounts` | Accounts people add, with the current balance |
| `ledger_accounts` | The ledger side of each account and goal, plus system accounts |
| `transaction_categories` | Income and expense categories |
| `financial_transactions` | One row for each posting: type, date, description, retry key |
| `ledger_entries` | The debit and credit lines of each posting |
| `ledger_audit_events` | An append-only log of ledger activity |
| `savings_goals` | Target, date, status and funding account |
| `countries` | 249 ISO 3166-1 countries and their currency |
| `country_identity_documents` | Document types. All disabled |
| `integration_providers`, `country_integration_providers` | Providers FINWATCH has an adapter for, how far each is checked, and the evidence. Both empty |
| `provider_institutions` | Which providers can serve an institution, in which order, and how far each is checked. Empty |
| `identity_audit_events` | Country choices and changes, sign-ins, wrong passwords, and password and passkey changes |
| `investment_holdings` | One investment a person tracks: kind, symbol, quantity, amount paid and currency |
| `country_institutions` | Banks and mobile money services by country, and how far FINWATCH is with each |
| `provider_connections` | One person's link to one institution, through one provider: consent, status, last update and last problem |
| `provider_connection_secrets` | Encrypted tokens. Deleted when the permission ends |
| `provider_authorization_attempts` | A visit to an institution's page: hashed state, encrypted PKCE secret, expiry |
| `linked_accounts` | Accounts an institution reported, whether each is followed, and the balance it gave |
| `external_transactions` | Every line an institution reported, what became of it, and why it waits for the person |
| `external_balances` | The balances an institution reported, kept for 13 months |
| `provider_connection_events` | An append-only log of what happened to each connection. No tokens or amounts |
| `provider_webhook_events` | Hashes of provider notifications already handled, kept for 30 days |
| `consents` | One permission: person, provider, purpose, policy version, status, start, end and revocation |
| `consent_scopes` | The things a consent allows |
| `consent_events` | An append-only log of consents given, revoked and expired |
| `account_deletion_surveys` | Anonymous answers about why someone left |

The view `v_ledger_balance_reconciliation` compares each stored balance with the sum of its ledger
entries. Every `difference` should be zero:

```sql
SELECT * FROM v_ledger_balance_reconciliation WHERE difference <> 0;
```

## Rules for money

- Amounts are `DECIMAL(24, 8)`. Java uses `BigDecimal`.
- Every posting has at least two entries in one currency, and its debits equal its credits.
- Posted transactions, their entries and ledger audit events cannot be changed. Triggers enforce
  this. Mistakes are corrected with a new reversal or an opposite transfer.
- `(tenant_id, idempotency_key)` is unique, so a repeated request cannot post twice.
- A transaction can be reversed once.
- A goal's saved amount is worked out from its ledger entries and is not stored.
- Income debits the account and credits `INCOME`. An expense debits `EXPENSE` and credits the account.
  A transfer debits the destination and credits the source.

## Keeping workspaces apart

Financial tables carry `tenant_id`. Foreign keys between them include it, so a row in one workspace
cannot point to a row in another. Queries also filter by the workspace of the signed-in person.

## Rules for consent

- A generated column makes one active consent per person, provider and purpose unique. Ended consents
  stay as history.
- Triggers allow a consent only to end, once. Its purpose, provider, policy version and dates never
  change. Scopes must fit the purpose, and none can be added after consent is given.
- A consent refers to a workspace membership, so it cannot exist for someone outside the workspace.
- A consent whose end date has passed is treated as expired at once. The stored status changes to
  `EXPIRED`, with its event, when the person next gives that consent.

## Migrations

| Version | Adds |
|---|---|
| V1 | Workspaces |
| V2 | Users, memberships, verification and recovery tokens |
| V3 | Credential version, which ends old sessions after a password reset |
| V4 | Financial accounts |
| V5 | Ledger, categories, audit events, triggers and the reconciliation view |
| V6 | Date of birth, policy acceptance, verification codes, security questions |
| V7 | Savings goals |
| V8 | Country registry and identity audit events |
| V9 | Last four digits of an account number |
| V10 | Account deletion and its anonymous survey |
| V11 | Consents, their scopes and their event log |
| V12 | Investments a person tracks; prices are never stored |
| V13 | Bank and mobile money names to choose from, by country |
| V14 | Passkeys: public keys only |
| V15 | Provider connections, encrypted tokens, linked accounts, and a status for each institution |
| V16 | Stages and evidence for providers, several providers for an institution, and a consent for each institution |
| V17 | Lines and balances that institutions reported, apart from the ledger |

Never edit a migration that has been applied. Add a new one.

V5, V7, V10, V11, V15 and V16 create triggers. With binary logging on, MySQL needs
`log_bin_trust_function_creators` enabled for the user that runs them. Docker Compose sets it locally.

## Deleting and backing up

- Archiving an account or a category hides it and keeps its history.
- Deleting a FINWATCH account erases the workspace and the person in one transaction. Triggers allow
  it only for the workspace named in the session variable `@finwatch_erasing_tenant`.
- A new table that refers to a workspace or person must be added to `JdbcAccountEraser`.
  `AccountDeletionIntegrationTest` fails until it is.
- The local setup has no automatic backup; its data lives in the Docker volume `mysql_data`. The online
  setup saves one every day. See [Going online](../development/going-online.md).
