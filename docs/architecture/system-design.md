# System design

How FINWATCH fits together today. [Foundation v1](foundation-v1.md) records the detailed decisions
behind it, and [Global integrations](global-integrations.md) describes connections to institutions.

## Parts

```mermaid
flowchart LR
    B[Browser] -->|pages| F[Frontend: React and Vite, port 5173]
    B -->|/api requests| F
    F -->|proxied /api| A[Backend: Spring Boot, port 8080]
    A -->|JDBC| D[(MySQL 8.4)]
    A -->|SMTP, optional| M[Email provider]
```

- In local development the Vite server serves the pages and passes `/api` to the backend, so the
  browser sees one address. This is a development server. For a public server see [Going online](../development/going-online.md).
- There is one backend process, with no message queue, cache server or scheduled job.
- Sign-in sessions are held in the backend's memory. Restarting it signs everyone out, and running
  more than one copy would need shared session storage.
- The website's fonts are loaded from Google Fonts.

## Backend modules

Each module is a package under `backend/src/main/java/com/finwatch`.

| Module | Does | Uses |
|---|---|---|
| `identity` | Registration, verification, sign-in, recovery, account deletion | `country` |
| `country` | Country list, currencies and which services are available | |
| `account` | Accounts people add by hand; archive and restore | |
| `ledger` | Income, expenses, reversals, transfers, categories; opens a ledger account for each new account | `account` |
| `savings` | Goals, contributions and withdrawals, posted through the ledger | `ledger`, `account` |
| `dashboard` | Read-only totals for a period | `account`, `savings`, `ledger` |
| `analytics` | Read-only reports for a calendar period or chosen dates, with comparisons | `dashboard`, `account`, `savings`, `ledger` |
| `activity` | Public combined counts, kept for five minutes | |
| `consent` | Permissions people give, and the check before a provider is used | `identity`, `country` |
| `providers` | The common provider interface, token encryption and outgoing requests. No adapter yet | `consent`, `identity` |
| `connection` | Connecting institutions, choosing accounts, updates and disconnecting | `providers`, `consent`, `country`, `account`, `ledger` |
| `config` | Security rules and the session check | `identity` |

Modules with private endpoints also use `identity` to know who is signed in.

Inside a module, code is layered:

1. `api`: controllers, request checks and response shapes.
2. `application`: use cases, transactions and the interfaces the module needs.
3. `domain`: business rules without Spring or SQL. Only `account`, `analytics`, `ledger`,
   `savings`, `consent` and `connection` have one.
4. `infrastructure`: SQL and email.

## How a change is saved

Recording an expense, as an example:

1. The browser gets a CSRF token, then sends the expense with an `Idempotency-Key`.
2. Spring Security checks the session and the token. A filter checks that the password has not been
   reset since the person signed in.
3. The controller checks the fields and takes the workspace from the session.
4. The ledger locks the account row, writes balanced debit and credit entries, updates the stored
   balance and adds an audit event, all in one database transaction.
5. Database triggers refuse the posting if the entries do not balance.
6. Sending the same request again with the same key returns the first result and saves nothing new.

## Reading money back

- The dashboard adds up posted ledger entries in SQL. Currencies are never combined.
- `/api/v1/reports` gives report figures. It shares the dashboard's balance query and its rule for what
  counts, so the two cannot disagree. The Reports and Insights pages do not use it yet: the frontend
  still works them out from `/api/v1/dashboard`.
- Transactions, transfers, savings, dashboard and report responses carry money as text to keep every decimal.
  Account balances are sent as JSON numbers, which the frontend reads from the raw text for the same
  reason.

## Frontend

- React with TypeScript and no router or state library. `App.tsx` maps addresses to pages.
- `api/` holds the calls to the backend, `components/` the pages, and `utils/` the shared rules.
- Phones up to 720 px wide get their own components for some pages. Wider screens use the full layout.
- Amounts are handled as decimal text and `BigInt`, not floating-point numbers. Ordinary numbers are
  used only for chart sizes, percentages and ordering.
