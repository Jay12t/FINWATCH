# Security architecture

What protects FINWATCH today, and what does not yet. No legal or regulatory compliance is claimed.

## Who can call what

Defined in `SecurityConfiguration`:

| Access | Paths |
|---|---|
| Public | `/actuator/health`, `/swagger-ui/**`, `/v3/api-docs/**` |
| Public, `GET` only | `/api/v1/auth/csrf`, `/api/v1/countries`, `/api/v1/activity` |
| Public, `POST` with a CSRF token | Register, login, verification, resend and password recovery |
| Signed in | Everything else under `/api/v1` |
| Refused | Every other path |

`/api/v1/activity` returns combined counts only: no names, amounts or records.

## Passwords and codes

| Item | Rule |
|---|---|
| Password | At least 12 characters and at most 72 bytes; stored with BCrypt at strength 12 |
| Verification code | Six digits, valid for 1 minute, 3 attempts, BCrypt hash |
| Resending a code | After 60 seconds, at most 5 in an hour |
| Recovery link | Valid for 30 minutes, used once, stored as a SHA-256 hash |
| Security question | Optional; the answer is hashed, and 5 wrong answers end the recovery link |

Registering an email that already exists gives the same answer as a new one, and recovery does not
say whether an address is known.

## Sessions

- Sessions are kept on the server. The browser holds only an HttpOnly, SameSite=Lax cookie.
- Cookies are `Secure` unless `SESSION_COOKIE_SECURE=false`, which is for local HTTP only.
- The session ID changes at sign-in.
- Resetting a password raises the person's credential version. Older sessions are ended at their next
  request.
- Changes need a CSRF token from `GET /api/v1/auth/csrf`.
- Only origins listed in `FRONTEND_ORIGINS` may call the API from another address.

## Keeping people's records apart

- The workspace comes from the signed-in session. It is never read from the request.
- Queries filter by workspace. A record in another workspace is reported as not found.
- Foreign keys include the workspace, so the database refuses links between workspaces.
- Integration tests cover access from another workspace.

## Protecting the records

- Requests that move money need an `Idempotency-Key`, so a retry cannot post twice.
- Triggers stop changes to posted entries and audit events.
- Account numbers are limited to the last four digits by both the API and the database.
- Bank passwords, PINs and one-time codes have no field and must never be collected.
- Deleting an account needs the password, and erases the person's records from the live database.
  Backups made earlier would still hold them.
- Email failures are logged by error type, without the address or the message.

## Secrets

- `.env` is ignored by Git. `.env.example` holds names and safe defaults only.
- Never put a secret in code, documentation, an issue or a commit message.
- Production should use a managed secret store. None is set up yet.

## Known gaps

These must be closed before a public release.

1. Wrong password attempts at sign-in are not limited.
2. There is no second sign-in step such as an authenticator app.
3. Production hosting, HTTPS, backups and monitoring do not exist yet.
4. The API description pages are public. Decide whether production should show them.
5. The terms and privacy pages are drafts without a legal review.
6. Sign-ins and password changes are not written to an audit log.
7. No independent security test has been done.
8. Any signed-in member of a workspace has the same access. Roles are stored, but only personal
   workspaces with one owner can be created today.

## If a secret leaks

1. Replace it at its provider first. For Gmail, delete the app password and create another.
2. Update `.env` and recreate the backend with `docker compose up -d backend`.
3. Removing it from Git history is not enough by itself. Treat any committed secret as known.
