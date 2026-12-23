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
   frontend at <http://localhost:5173>.

The backend and API documentation are not yet feature-complete. Business
endpoints remain denied until authentication and authorization are implemented.

## Tests

Run backend unit and integration tests with
`.\backend\mvnw.cmd -f backend\pom.xml verify`. MySQL integration tests use
Testcontainers and are skipped when Docker is unavailable. In PowerShell, run
frontend checks with `npm.cmd --prefix frontend test` and
`npm.cmd --prefix frontend run build`.

See [the Foundation v1 architecture](docs/architecture/foundation-v1.md) for
module boundaries, security requirements, data design, and milestone scope.
