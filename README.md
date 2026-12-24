# FINWATCH

FINWATCH is a financial monitoring platform under development. The current
repository milestone establishes the backend, frontend, database migration,
and local development foundations. No bank or mobile-money provider integration
is operational.

## Technology

- Java 21 and Spring Boot, built with the Maven Wrapper
- React and TypeScript with Vite
- MySQL with Flyway-managed schema migrations
- Docker Compose for local development

## Local development

Prerequisites: Java 21, Node.js 24, npm, and Docker Desktop with Docker Compose.

1. Copy `.env.example` to `.env` and set unique local development values. Do not
   commit `.env` or use development credentials outside your machine.
2. Start the services with `docker compose up --build`.
3. Check backend health at <http://localhost:8080/actuator/health> and the
   frontend at <http://localhost:5173/>.

The backend identity stage provides registration, login/logout, current-session,
email-verification, and password-recovery endpoints under `/api/v1/auth`.
Business APIs other than authentication still require a session and are denied
until their capabilities are implemented. The dashboard has not yet been
connected to authenticated account data.

Verification and recovery email delivery requires SMTP. Configure
`FINWATCH_EMAIL_SMTP_ENABLED=true`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`,
`SMTP_PASSWORD`, and `FINWATCH_EMAIL_FROM` in the untracked local `.env` only
after obtaining valid mail-provider settings. Never commit those values.
Leave SMTP disabled until configured; registration and recovery return an
explicit service-unavailable response while email delivery is unavailable.
For local plain-HTTP development, `SESSION_COOKIE_SECURE=false`; production
should retain secure cookies and use HTTPS.

## Tests

Run backend unit and integration tests with
`.\backend\mvnw.cmd -f backend\pom.xml verify`. MySQL integration tests use
Testcontainers and are skipped when Docker is unavailable. In PowerShell, run
frontend checks with `npm.cmd --prefix frontend test` and
`npm.cmd --prefix frontend run build`.

See [the Foundation v1 architecture](docs/architecture/foundation-v1.md) for
module boundaries, security requirements, data design, and milestone scope.
