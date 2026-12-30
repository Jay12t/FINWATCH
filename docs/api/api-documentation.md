# API documentation

The backend's REST API, under `/api/v1`. It is made for the FINWATCH website and is not a public API.

While the backend is running **on your own computer**, the generated description is at these local
development addresses:

- `http://localhost:8080/swagger-ui/index.html`
- `http://localhost:8080/v3/api-docs`

Who may call each path is set out in the [security architecture](../architecture/security-architecture.md).

## Signing in

1. `GET /api/v1/auth/csrf` returns `headerName` and `token`, and sets a cookie.
2. `POST /api/v1/auth/login` with `email` and `password`, sending the token in that header.
3. Keep the cookies for later requests. The website asks for a CSRF token before each change.

Every `POST`, `PUT`, `PATCH` and `DELETE` needs the CSRF header, `X-XSRF-TOKEN`.

## Conventions

- **Money** has up to 16 digits before the decimal point and 8 after. Transactions, transfers, savings
  and dashboard responses send it as text, such as `"120.5"`. Account balances are JSON numbers, so
  read them without rounding.
- **Dates** are `YYYY-MM-DD`. IDs are UUIDs. Currencies are 3 to 12 capital letters or digits.
- **Retries:** requests marked with a key need an `Idempotency-Key` header, a new value for each new
  action. Repeating a request with the same key returns the first result with `200` in place of `201`.
  Using the key for something different returns `409`.
- **Pages:** lists marked "paged" take `page` from 0 and `size` from 1 to 100, 25 by default. They
  return `items`, `page`, `size` and `totalItems`.

## Endpoints

### Identity

| Method and path | Access | Purpose |
|---|---|---|
| `GET /auth/csrf` | Public | Get a CSRF token |
| `GET /auth/registration` | Public | Whether an invitation code is needed to join |
| `POST /auth/register` | Public | Create an account and send a code. Takes `inviteCode` when one is needed |
| `POST /auth/verify-email` | Public | Confirm the emailed code |
| `POST /auth/verification-resend` | Public | Send another code |
| `POST /auth/login` | Public | Sign in |
| `POST /auth/logout` | CSRF token | Sign out |
| `GET /auth/me` | Signed in | The current person |
| `POST /auth/password-recovery` | Public | Email a recovery link |
| `POST /auth/password-reset/challenge` | Public | Get the security question for a link, if one is set |
| `POST /auth/password-reset` | Public | Set a new password |
| `POST /auth/password-change` | Signed in | Change the password; needs the current one, and ends other sessions |
| `POST /auth/security-question` | Signed in | Set the recovery question |
| `GET /auth/sign-ins` | Signed in | The person's sign-ins, wrong passwords, and password and passkey changes from the last 90 days |
| `GET /auth/passkeys` | Signed in | The person's passkeys |
| `POST /auth/passkeys/options` | Signed in | Start adding a passkey; needs the password |
| `POST /auth/passkeys` | Signed in | Finish adding it |
| `DELETE /auth/passkeys/{id}` | Signed in | Remove a passkey, and end other sessions |
| `POST /auth/passkeys/sign-in/options` | Public | Start signing in with a passkey |
| `POST /auth/passkeys/sign-in` | Public | Finish signing in |
| `POST /auth/account-deletion` | Signed in | Erase the account; needs the password |

### Investments

| Method and path | Access | Purpose |
|---|---|---|
| `GET /investments` | Signed in | What the person owns, valued at the latest prices |
| `GET /investments/instruments` | Signed in | Coins or Ghana shares that can be tracked, with prices |
| `POST /investments` | Signed in | Track an investment |
| `PUT /investments/{id}` | Signed in | Change how much is owned or was paid |
| `DELETE /investments/{id}` | Signed in | Stop tracking it |

### News

| Method and path | Access | Purpose |
|---|---|---|
| `GET /news/headlines` | Signed in | Newest central bank announcements, with links to their publishers |

### Country and onboarding

| Method and path | Access | Purpose |
|---|---|---|
| `GET /countries` | Public | Countries that can be chosen |
| `GET /countries/{code}` | Signed in | A country and the services available there |
| `GET /onboarding` | Signed in | Which setup steps are done |
| `PUT /onboarding/profile` | Signed in | Save the country |

### Accounts

All need a session.

| Method and path | Purpose |
|---|---|
| `GET /accounts` | List accounts; `includeArchived=true` adds removed ones |
| `POST /accounts` | Add an account with its current balance |
| `GET /accounts/{accountId}` | One account |
| `PUT /accounts/{accountId}` | Change its details, not its balance |
| `PATCH /accounts/{accountId}/status` | Change its status |
| `PATCH /accounts/{accountId}/tracking` | Include it in totals, or leave it out |
| `DELETE /accounts/{accountId}` | Archive it; the history is kept |
| `POST /accounts/{accountId}/restore` | Bring back an archived account |

### Transactions and categories

All need a session.

| Method and path | Key | Purpose |
|---|---|---|
| `GET /transactions` | | Paged history. Filters: `accountId`, `type`, `from`, `to`, `trackedOnly` |
| `POST /transactions` | Yes | Record income or an expense |
| `GET /transactions/{transactionId}` | | One transaction |
| `POST /transactions/{transactionId}/reversal` | Yes | Undo income or an expense, once |
| `GET /transaction-categories` | | List categories |
| `POST /transaction-categories` | | Add a category |
| `DELETE /transaction-categories/{categoryId}` | | Archive a category |

### Transfers

All need a session.

| Method and path | Key | Purpose |
|---|---|---|
| `POST /statement-imports/check` | | Say which statement lines are recorded already; saves nothing |
| `POST /statement-imports` | | Record up to 500 chosen lines together, or none |
| `GET /statement-imports` | | Imports that can be deleted, with the balance now and afterwards; those on archived accounts too |
| `DELETE /statement-imports/{importId}` | | Take back one import: each line is cancelled on its own day and leaves the history |
| `GET /transfers` | | Paged list |
| `POST /transfers` | Yes | Move money between two active asset accounts in one currency |
| `GET /transfers/{transferId}` | | One transfer |

### Savings goals

All need a session.

| Method and path | Key | Purpose |
|---|---|---|
| `GET /savings-goals` | | Goals and totals for each currency |
| `POST /savings-goals` | Yes | Create a goal |
| `GET /savings-goals/{goalId}` | | One goal |
| `PUT /savings-goals/{goalId}` | | Change its details, not its currency |
| `PATCH /savings-goals/{goalId}/status` | | Pause, resume, complete or cancel |
| `POST /savings-goals/{goalId}/contributions` | Yes | Move money in |
| `POST /savings-goals/{goalId}/withdrawals` | Yes | Move money out |
| `GET /savings-goals/{goalId}/movements` | | Paged history |

### Consent

All need a session. People see and change only their own consents.

| Method and path | Purpose |
|---|---|
| `GET /consents/purposes` | What can be agreed to, for how long, and the current policy version |
| `GET /consents` | Your consents, newest first; `activeOnly=true` leaves out ended ones |
| `GET /consents/{consentId}` | One consent with its status: `ACTIVE`, `REVOKED` or `EXPIRED` |
| `POST /consents` | Give consent, using `providerCode`, `purpose`, `scopes` and `policyVersion` |
| `POST /consents/{consentId}/revocation` | Revoke it. Repeating this changes nothing |

Connecting an institution records its own consent. No provider is available yet, so `POST /consents` is refused with `409`. It also gives `409` when the
policy version is out of date or an active consent already exists, and `400` when a scope does not
belong to the purpose. Consent times are UTC and have no time zone in the text.

### Connections

All need a session, except notifications. People see and change only their own connections.

| Method and path | Purpose |
|---|---|
| `GET /connections/countries` | Countries with listed institutions, and how many of those can be connected |
| `GET /connections/institutions` | Institutions in your country or in `country`, the real status of each, what can be asked for, and `providerName`, the company that would read the data |
| `GET /connections` | Your connections, their accounts, last update, last problem, and how each balance compares |
| `POST /connections` | Give consent with `institutionCode`, `scopes`, `policyVersion` and an optional `countryCode`. Returns `authorizationPage`, or `window` with the settings of a provider that opens a window |
| `POST /connections/authorization` | Finish with the `state`, `code` and `issuer` the institution sent back |
| `PUT /connections/{id}/accounts` | Choose the accounts to follow, using `accountIds`. `joinTo` maps one to a FINWATCH account you already have |
| `POST /connections/{id}/update` | Read again. Does nothing within a minute of the last time |
| `DELETE /connections/{id}` | Disconnect, end the consent and delete the tokens |
| `GET /connections/review` | Lines that count nowhere until you decide, with the line or record each may belong with |
| `POST /connections/review/{id}` | Decide with `decision`: `CONFIRM` the suggestion, `SEPARATE` to record it on its own or keep the record, or `IGNORE` |
| `POST /provider-notifications/{provider}` | For providers only: `204` when the signature is genuine, otherwise `401` |

Only an institution with status `ACTIVE` can be connected. None is today, so `POST /connections` gives `409`.
A problem at the provider during an update is not an error: the answer is `200` with `lastError` set.
`permissionEndsAt` is UTC without a time zone in the text; the other times end in `Z`.

`reason` in a review is `POSSIBLE_DUPLICATE`, `POSSIBLE_TRANSFER`, `POSSIBLE_REVERSAL`, `CHANGED` or `WITHDRAWN`. A line
that is already recorded cannot be ignored (`400`). `409` means the records changed since, or the choice would make a
balance wrong; the message says which.

A followed account has `difference`, the institution's balance less `finwatchBalance` and `setAside` (savings goals).
`reconciliation` is `AGREES`, `WAITING` (the difference is exactly the waiting lines), `DIFFERENT`, or `UNKNOWN` when the
institution gave no balance in the last three days.

### Totals

| Method and path | Access | Purpose |
|---|---|---|
| `GET /dashboard` | Signed in | Totals for each currency from `from` to an optional `to`, up to 5 years. Without `to` it also gives the balance as candles |
| `GET /reports` | Signed in | Income, expenses, cash flow, account activity and savings for one period |
| `GET /activity` | Public | Combined platform counts, refreshed every five minutes |

Reports take these values:

| Name | Value |
|---|---|
| `period` | `DAY`, `WEEK` (from Monday), `MONTH`, `QUARTER`, `YEAR` or `CUSTOM` |
| `date` | Any day in the period. Today when left out |
| `from`, `to` | Both needed for `CUSTOM`, up to 5 years |
| `step` | `DAY`, `WEEK`, `MONTH`, `QUARTER` or `YEAR` for the trend. Chosen to suit the period when left out |
| `compare` | `PREVIOUS` (when left out), `YEAR_BEFORE` or `NONE` |

An unfinished period is compared with the same part of the earlier one. `compared` is `false` for a currency
without records by the end of the earlier period. In `balances`, `opening` and all `movements` add up to
`closing` on every account.

## Example

Recording an expense. Replace the parts in capitals:

```http
POST /api/v1/transactions
Content-Type: application/json
X-XSRF-TOKEN: TOKEN_FROM_CSRF
Idempotency-Key: NEW_UUID

{
  "type": "EXPENSE",
  "accountId": "ACCOUNT_ID",
  "amount": "18.50",
  "currency": "GHS",
  "categoryId": null,
  "description": "Bus fare",
  "occurredOn": "2026-03-14"
}
```

## Errors

Most errors are `application/problem+json`, with a `detail` that is safe to show. `401` and `403`
from the security layer may have no `detail`.

| Status | Meaning |
|---|---|
| `400` | A value is missing or not allowed |
| `401` | Not signed in, wrong sign-in details, or a path that is not open |
| `403` | The CSRF token is missing or wrong, or consent is missing |
| `404` | Not found, or it belongs to someone else |
| `409` | Refused in the current state, such as not enough money or a reused key |
| `429` | Too many sign-in attempts or emails were requested |
| `502` | An institution did not answer properly while connecting |
| `503` | Email is not set up, or could not be sent |
