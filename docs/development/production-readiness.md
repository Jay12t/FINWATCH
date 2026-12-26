# Production readiness

What FINWATCH needs before a public launch, checked against the code on 26 December 2026.

**Result: not ready for a public launch.** The money records are the strongest part. Outdated software,
missing monitoring, untested recovery on a real server and the legal work stand in the way. Bank
connections are not needed for a first launch with accounts that people add themselves.

This is a review of the project by its developers, not an independent security test or legal advice.

## Summary

| Area | State | Main gap |
|---|---|---|
| 1. Sign-in and account security | Partly built | No second sign-in step and no record of sign-ins |
| 2. Keeping workspaces apart | Built for personal workspaces | Roles are stored but not enforced |
| 3. Database security and backups | Partly built | Backups stay on the same server; the app's database user has too many rights |
| 4. Financial transaction integrity | Built | No scheduled check of balances |
| 5. Consent | Mostly built | The consent text has no legal review |
| 6. Financial institution directory | Built | Checked closely for Ghana only |
| 7. External providers | Framework built | No contract, adapter or legal route |
| 8. API security and rate limits | Partly built | Outdated software; only sign-in and email are limited |
| 9. Privacy and regulation | Drafts only | No legal review, operator name or confirmed registration |
| 10. Monitoring, logs and recovery | Mostly missing | Nobody is told when FINWATCH fails |

## Findings

### 1. Sign-in and account security

- **Built:** passkeys, BCrypt passwords of at least 12 characters, email verification, single-use recovery links,
  sign-in and email limits, CSRF protection, a new session ID at sign-in, protected cookies, and older
  sessions ended after a password reset.
- **Partly built:** limits and sessions are kept in memory. A restart signs everyone out and clears the
  limits, and only one backend process can run.
- **Built:** a history of sign-ins, wrong passwords, and password and passkey changes in Settings.
- **Missing:** a second sign-in step, a list of active sessions, an email when a password changes, and a check against known leaked passwords.

### 2. Keeping workspaces apart

- **Built:** the workspace comes only from the session, queries filter by it, and foreign keys include
  it. Tests try to reach another workspace in accounts, transactions, transfers, savings and consent.
- **Missing:** permission rules for roles. This matters only once a workspace can have several people.

### 3. Database security and backups

- **Built:** the online setup gives MySQL no public port, and a daily backup that was restored
  successfully on a developer's computer.
- **Partly built:** backups are kept for 7 days, unencrypted, on the same server. The database user the
  app uses can also change tables and remove triggers.
- **Missing:** an encrypted copy elsewhere, a regular restore test, a separate user for migrations, a
  managed place for secrets, and a decision on disk encryption.
- **On the developer's computer:** the development MySQL port accepts connections from the local network.

### 4. Financial transaction integrity

- **Built:** double-entry records in one database transaction, exact decimals, required idempotency
  keys, corrections by reversal, and triggers that protect posted records. Tests cover simultaneous
  requests, failures part way and overdrawing.
- **Missing:** a scheduled run of `v_ledger_balance_reconciliation` with an alert. Tests compare
  balances, but nothing does so on live data.

### 5. Consent

- **Built:** purpose and scope rules, expiry, revoking, history, and a check before every provider use.
- **Built:** consent is given for each kind of data when connecting, and ends by disconnecting on Accounts.
- **Missing:** a reviewed consent text, and reminders before expiry.

### 6. Financial institution directory

- **Built:** `country_institutions` lists banks and mobile money services by country, with a status for each.
  `integration_providers` lists who FINWATCH reads from, which may be one company for several institutions.

### 7. External providers

- **Built:** the approval path, encrypted tokens, notifications, imports without duplicates, limits, retries and
  disconnecting. See [Global integrations](../architecture/global-integrations.md).
- **Missing:** a contracted provider and its adapter. No institution in Ghana offers a public way to do this
  today: see [Ghana's institutions](../architecture/ghana-institutions.md).
- **Before the first one:** a safe place for the token key, and updates without the person being there if wanted.

### 8. API security and rate limits

- **Built:** every path is refused unless allowed, input is checked, only listed websites may call the
  API, and the online setup hides the health check and API description and adds security headers.
- **Partly built:** only sign-in and email requests are limited.
- **Built:** GitHub runs every test and looks for known problems in the libraries on each pull request.
- **Missing:** limits for other requests, and an independent security test. Containers run as the root user.
- **Updated on 26 December 2026:** Vite 7.3.8, Vitest 4.1.12 and Spring Boot 3.5.16, with newer Tomcat,
  Jackson, Log4j and Commons Lang than Spring Boot brings. `npm audit` finds nothing.
- **Outdated:** the [OSV database](https://osv.dev) still lists 9 problems in the Spring 3.5 line. Its fixes are
  only in Spring Boot 4. Most are in features FINWATCH does not use, such as server-sent events, XSLT pages and
  Spring Boot's own request matchers. The rest still make step 3 worth doing before the public launch.

### 9. Privacy and regulation

- **Built:** account deletion, records of the accepted policy version, no bank passwords or full account
  numbers, and draft terms and privacy pages.
- **Missing:** who operates FINWATCH, a contact address, a reviewed policy, how long data is kept, a way
  to download all your own data, and a plan for telling people about a data leak.
- **To confirm with a Ghanaian lawyer:** Ghana's Data Protection Commission says organisations that
  handle personal data must register. The Bank of Ghana has worked on an open banking directive with
  approval for third parties, whose status is unclear. Ask before connecting any bank.

### 10. Monitoring, logs and recovery

- **Built:** structured logs, a private health check, and services that restart after a crash.
- **Missing:** an outside check that FINWATCH is up, alerts for errors, disk space and failed backups,
  kept logs, a target for how much data and time may be lost, and a written, practised recovery plan.

## Plan

Each step should be finished and tested before the ones that depend on it.

### Priority 1: before any public user

| # | Work | Depends on | How it is tested |
|---|---|---|---|
| 1 | Update Vite, Vitest and Spring Boot to 3.5.16 (done) | Nothing | All tests, a build, `npm audit` clean |
| 2 | Run tests and dependency checks on every change (done) | 1 | A deliberate failure is stopped |
| 3 | Move to a Spring Boot line with free support | 2 | All tests, sign-in and migration checks on a copy of real data |
| 4 | Record sign-ins, failures and password changes (done) | Nothing | Integration tests; no passwords or codes in the records |
| 5 | Separate database users for the app and for migrations | Nothing | The app user cannot change tables or triggers; account deletion still works |
| 6 | Encrypted backups in another place | A server | A timed restore on an empty server |
| 7 | Uptime check, alerts and a balance check every day | A server | Stop a service, fail a backup, and unbalance a copy; an alert arrives each time |
| 8 | Legal review, operator details, registration | A lawyer | The published pages match what FINWATCH does |
| 9 | Written recovery plan | 6, 7 | A practice run by someone following only the text |

### Priority 2: before a wider launch

| # | Work | Depends on | How it is tested |
|---|---|---|---|
| 10 | Second sign-in step with recovery codes | 4 | Reused, expired and guessed codes are refused |
| 11 | Limits for other requests | Nothing | Normal use passes; a flood gets `429` |
| 12 | Sessions and limits that survive a restart | 3 | Restart during use; run two backends |
| 13 | Download of all your own data | 8 | Holds everything for one person and nothing from another |
| 14 | Containers without the root user | 1 | The online setup check |
| 15 | Independent security test | 1 to 14 | Serious findings fixed and tested again |

### Priority 3: bank connections

| # | Work | Depends on | How it is tested |
|---|---|---|---|
| 16 | Institution directory as reference data (done) | Nothing | Country filters, duplicates, and existing accounts unchanged |
| 17 | Choose a provider and confirm the legal route | 8 | Signed agreement and written legal advice |
| 18 | Consent page (built, text not reviewed) | 17 | Give, revoke and expire, on phone and computer |
| 19 | First provider adapter (the framework is done) | 15, 16, 17, 18 | The provider's own test system, revoked consent, failures and forged callbacks |
| 20 | Imports into the ledger (done with a stand-in bank) | 19 | Duplicates, retries and balances that disagree |

Roles for shared workspaces can wait until they are wanted. Before charging customers, sort out the
licenses in [Outside news and prices](../architecture/outside-data.md).
