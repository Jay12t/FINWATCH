# FINWATCH

FINWATCH helps people record and understand their money. You add your own accounts, record what
comes in and goes out, set savings goals, and see reports built from those records.

It is **under development and has not been released**. FINWATCH does not hold or move real money,
and no bank or mobile money provider is connected. Every account and balance is typed in by its owner.

> **Repository access:** this repository is private. GitHub shows "404" for every page in it,
> including the documents linked below, unless you are signed in to an account that has access.

## How to open FINWATCH

You cannot use the app from GitHub. GitHub only stores the code, and FINWATCH runs on your own computer.

**First time on this computer?** Follow the [setup guide](docs/development/setup-guide.md) once, then
come back here.

### On your computer

1. Open **Docker Desktop** and wait until it says it is running.
2. Open PowerShell in the FINWATCH folder and run:

   ```powershell
   docker compose up -d
   ```

3. Wait about a minute, then type this address into your browser: `http://localhost:5173`
4. Sign in, or create an account.

### On your phone

1. Connect the phone to the same Wi-Fi as the computer.
2. On the computer, run `ipconfig` in PowerShell and find the **IPv4 Address**. It looks like
   `192.168.1.20`.
3. On the phone, type `http://`, then that number, then `:5173`. For example:
   `http://192.168.1.20:5173`

### If it does not open

| What you see | What to do |
|---|---|
| The page does not load | Check that Docker Desktop is running, then repeat step 2 |
| It opens on the computer but not the phone | Check both use the same Wi-Fi, and look up the IPv4 address again because it can change |
| "We can't connect right now" | Wait a minute for FINWATCH to finish starting, then try again |

The computer must stay on while you use FINWATCH, on the phone too. People outside your Wi-Fi cannot
open it, because it is not on the internet yet.

**The rest of this page is for developers.** You do not need it to use the app.

## Contents

- [How to open FINWATCH](#how-to-open-finwatch)
- [Features and implementation status](#features-and-implementation-status)
- [Technology stack](#technology-stack)
- [Architecture](#architecture)
- [Prerequisites](#prerequisites)
- [Installation](#installation)
- [Environment configuration](#environment-configuration)
- [Running the application](#running-the-application)
- [API documentation](#api-documentation)
- [Testing](#testing)
- [Project structure](#project-structure)
- [Security considerations](#security-considerations)
- [Roadmap](#roadmap)

## Features and implementation status

| Feature | Status | Notes |
|---|---|---|
| Registration, email verification, sign-in | Working | Needs an email (SMTP) account; people must be 18 or older |
| Invite-only sign-up | Working | Off unless an invitation code is set; can limit how many people join |
| Passkeys (Face ID, Touch ID, Windows Hello) | Working | Needs an `https` address, or `localhost` on this computer |
| Sign-in history | Working | Time and kind of device for 90 days; no address or location is kept |
| Password recovery and optional security question | Working | Needs SMTP |
| Country of residence | Working | 249 countries; sets the suggested currency |
| Accounts | Working | Added by hand: bank, mobile money, cash, savings, investment, cryptocurrency |
| Income and expenses | Working | Categories, filters, and reversal instead of editing |
| Transfers between your own accounts | Working | Both accounts must use the same currency |
| Savings goals | Working | Add, withdraw, pause, complete |
| Statement import | Working | Reads PDF, Excel and CSV statements in the browser; suggests a category for each line; you check every line before saving; an imported statement can be deleted whole |
| Overview, reports and insights | Working | Built only from your own records; reports for any period download as CSV |
| Delete account | Working | Erases the person's records from the live database |
| Phone layouts, light and dark themes | Working | |
| Terms and privacy pages | Draft | Not reviewed by a lawyer |
| Investments | Working | Crypto and Ghana Stock Exchange shares, entered by hand and valued at the latest free prices |
| Consent records | Working | Given when connecting an institution; refused until one is available |
| Identity verification | Not built | Interfaces only |
| Bank and mobile money connections | Ready, none connected | The whole path is built and tested with made-up banks, including duplicates, transfers and corrections. No real institution can be connected before an agreement |
| Notifications, shared workspaces, advice | Not built | |

## Technology stack

| Part | Technology |
|---|---|
| Backend | Java 21, Spring Boot 3.5, Spring Security, Maven Wrapper |
| Frontend | React 19, TypeScript, Vite 7 |
| Database | MySQL 8.4, with Flyway migrations |
| API description | OpenAPI through springdoc |
| Tests | JUnit 5, Testcontainers, Vitest, Testing Library |
| Local environment | Docker Compose |

## Architecture

FINWATCH is a modular monolith: one Spring Boot backend, one React frontend and one MySQL database.
Money is recorded in a double-entry ledger whose posted entries cannot be edited.

| Document | What it covers |
|---|---|
| [System design](docs/architecture/system-design.md) | The parts, the modules and how a request flows |
| [Database architecture](docs/architecture/database-architecture.md) | Tables, ledger rules and migrations |
| [Security architecture](docs/architecture/security-architecture.md) | Sign-in, sessions, data separation and known gaps |
| [Foundation v1](docs/architecture/foundation-v1.md) | Module boundaries, detailed ledger decisions and milestones |
| [Global integrations](docs/architecture/global-integrations.md) | The country registry, consent, and how connections work |
| [Financial connectivity](docs/architecture/financial-connectivity.md) | Research on providers, the design for real connections, and what is built |
| [Ghana's institutions](docs/architecture/ghana-institutions.md) | What each bank and mobile money service offers today, and what is missing |
| [Outside news and prices](docs/architecture/outside-data.md) | Where news and prices come from, and the terms |

## Prerequisites

To run FINWATCH:

- Docker Desktop with Docker Compose
- Git

To run the tests or work on the code outside Docker, also install:

- Java 21
- Node.js 24, which includes npm

## Installation

```powershell
git clone https://github.com/Jay12t/FINWATCH.git
```

```powershell
cd FINWATCH
```

```powershell
Copy-Item .env.example .env
```

Then fill in `.env` as described next. The [setup guide](docs/development/setup-guide.md) has every
step in detail, with help for common problems.

## Environment configuration

Settings are read from `.env`, which Git ignores. [`.env.example`](.env.example) lists every name
without any secret value.

| Setting | Needed | Purpose |
|---|---|---|
| `MYSQL_DATABASE`, `MYSQL_USER`, `MYSQL_PASSWORD`, `MYSQL_ROOT_PASSWORD` | Yes | Your own values for the local database |
| `FINWATCH_EMAIL_SMTP_ENABLED` | To register | Set to `true` once the SMTP settings are filled in |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_TLS_MODE`, `SMTP_USERNAME`, `SMTP_PASSWORD` | To register | The account that sends verification and recovery emails |
| `FINWATCH_EMAIL_FROM` | No | Sender address; defaults to `SMTP_USERNAME` |
| `FRONTEND_URL`, `FRONTEND_ORIGINS` | No | The website address used in emails, and the origins allowed to call the API |
| `SESSION_COOKIE_SECURE` | No | `false` only for local HTTP; must be `true` with HTTPS |

Registration and password recovery answer "service unavailable" until SMTP is configured.
Never commit `.env`, and never reuse local passwords anywhere else.

## Running the application

```powershell
docker compose up --build
```

These addresses are **local development endpoints**. They work only on the computer that is running
FINWATCH, and only while it is running. They are not public websites.

| Local address | What it is |
|---|---|
| `http://localhost:5173/` | The website |
| `http://localhost:8080/actuator/health` | Backend health check |
| `http://localhost:8080/swagger-ui/index.html` | Interactive API description |
| `localhost:3307` | MySQL, unless `MYSQL_PORT` is changed |

Stop everything with `docker compose down`. Your data is kept in a Docker volume. Adding `-v` to that
command deletes the data.

## API documentation

The [API documentation](docs/api/api-documentation.md) lists every endpoint, how to sign in, and the
rules for money and retries. While the backend is running, the generated OpenAPI description is at
the local addresses `http://localhost:8080/swagger-ui/index.html` and
`http://localhost:8080/v3/api-docs`.

## Testing

Run these from the repository folder in PowerShell.

Backend unit and integration tests:

```powershell
.\backend\mvnw.cmd -f backend\pom.xml verify
```

Frontend tests:

```powershell
npm.cmd --prefix frontend ci
```

```powershell
npm.cmd --prefix frontend test
```

Frontend type check and production build:

```powershell
npm.cmd --prefix frontend run build
```

The database tests start a temporary MySQL with Testcontainers. They are **skipped when Docker is not
running**, and a skipped test proves nothing.

GitHub also runs every test on each pull request, and looks for known security problems in the libraries.
A red cross means that something failed: do not merge until it is green. See `.github/workflows/tests.yml`.

## Project structure

```text
FINWATCH/
├── README.md
├── docker-compose.yml        Local MySQL, backend and frontend
├── docker-compose.online.yml For a public server
├── docker-compose.demo.yml   A test copy with invented data
├── .env.example              Setting names, without secrets
├── docs/
│   ├── architecture/         Design and decisions
│   ├── api/                  API documentation
│   └── development/          Setup guide
├── backend/
│   └── src/
│       ├── main/java/com/finwatch/
│       │   ├── account/      Accounts people add
│       │   ├── activity/     Public combined counts
│       │   ├── analytics/    Read-only reports
│       │   ├── config/       Security configuration
│       │   ├── connection/   Connecting institutions and reading accounts
│       │   ├── consent/      Permissions people give
│       │   ├── country/      Country registry
│       │   ├── dashboard/    Read-only totals
│       │   ├── identity/     Users, sign-in, email, account deletion
│       │   ├── ledger/       Transactions, transfers, categories
│       │   ├── providers/    Provider interface and encryption, no adapter
│       │   └── savings/      Savings goals
│       ├── main/resources/db/migration/   Flyway migrations
│       └── test/
└── frontend/
    └── src/
        ├── api/              Calls to the backend
        ├── components/       Pages and shared parts
        ├── content/          Terms and privacy text
        └── utils/            Money, dates, reports, insights
```

## Security considerations

- FINWATCH never asks for bank passwords, PINs or one-time codes, and keeps at most the last four
  digits of an account number.
- Passwords need at least 8 characters, common ones are refused, and they are stored as BCrypt hashes.
- Sign-in uses a server-side session in an HttpOnly cookie, and every change needs a CSRF token.
- Each person's records are kept apart by a workspace ID taken from the session, never from the request.
- Secrets belong in `.env` locally and in a managed secret store in production.
- Sign-in attempts and emails are limited, to slow down guessing.

There are known gaps to close before any public release. They are listed in the
[security architecture](docs/architecture/security-architecture.md#known-gaps).
No legal or regulatory compliance is claimed.

## Roadmap

Planned work, in no promised order or date:

1. Before a public release: work through [Production readiness](docs/development/production-readiness.md).
   [Going online](docs/development/going-online.md) covers the server. To show a test copy to a few
   people first, see [Showing FINWATCH to testers](docs/development/external-testing.md).
2. Identity verification through an authorised provider.
3. The first real bank or mobile money connection, so that transactions arrive without a statement file.

Both are covered in [Global integrations](docs/architecture/global-integrations.md). They
depend on contracting real providers and on legal review.
