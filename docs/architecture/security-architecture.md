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
| Public, `POST` with a provider's signature | `/api/v1/provider-notifications/{provider}` |
| Refused | Every other path |

`/api/v1/activity` returns combined counts only: no names, amounts or records.

## Passwords and codes

| Item | Rule |
|---|---|
| Password | At least 8 characters and at most 72 bytes, with common passwords refused; stored with BCrypt at strength 12 |
| Verification code | Six digits, valid for 1 minute, 3 attempts, BCrypt hash |
| Resending a code | After 60 seconds, at most 5 in an hour |
| Recovery link | Valid for 30 minutes, used once, stored as a SHA-256 hash |
| Security question | Optional; the answer is hashed, and 5 wrong answers end the recovery link |
| Sign-in attempts, in 15 minutes | 5 for one person from one address, 50 for one person, 50 from one address |
| Emails requested, in an hour | 20 from one address, and 3 recovery links for one person |

Correct passwords do not count towards the sign-in limits. Reaching a limit gives `429`, whether or not
the account exists.

Registering an email that already exists gives the same answer as a new one, and recovery does not
say whether an address is known.

Common passwords are refused in `CommonPasswords`: well-known words with digits or symbols added, keyboard runs,
and digits alone. At sign-up the person's own name and email are refused too.

## Agreeing to the policies

At sign-up the Terms and the Privacy Policy open in one window. "I agree" can be pressed only after scrolling to
the end, and "Create account" only after agreeing. The page enforces the scrolling. The server checks that both were
accepted and stores their versions, but it cannot prove that anyone read them.

## Invite-only sign-up

- `FINWATCH_INVITE_CODE` sets one shared code that people need to join. It must have at least 5 characters.
  It only decides who may join, and opens nobody's records.
- The online setup does not start until a code, or the word `open`, is chosen.
- A wrong code counts towards the limit for emails, so guessing stops after 20 tries an hour from one address.
- `FINWATCH_MAX_PEOPLE` limits how many people can join. When a code is set, only someone with it learns that it is full, and
  the answer is the same for an address that is already registered.

## Sign-in history

Settings shows a person their sign-ins, wrong passwords, and password and passkey changes from the last 90 days.

- Entries are in `identity_audit_events`. Each has the time and a short device name, such as "Chrome on Windows".
  The internet address, the location and the browser's full description are not kept.
- A browser can claim to be another one, so the device name is a hint, not proof.
- A sign-in is recorded just before its session opens. If it cannot be recorded, nobody gets in.
- Wrong passwords are recorded only for active accounts, and the answer to the visitor is the same either way.
  They are added up by day and device, so a guesser cannot push real sign-ins off the list.
- Not recorded: attempts stopped by the limits, refused passkeys, and wrong passwords typed inside Settings.
- Sign-ins older than 90 days are erased at the next sign-in. Deleting the account erases everything.

## Passkeys

A passkey is a second way to sign in. The password keeps working.

- Spring Security creates the challenges and checks the answers, with its WebAuthn library.
- A challenge is random, kept in the browser's own session, valid for five minutes and usable once.
- The device must check the person's face, fingerprint or PIN each time. FINWATCH never receives them.
- FINWATCH stores the public key. The private key stays on the device or in its maker's key store.
- Adding one needs the current password. A person can have ten, on different devices.
- Removing one ends the person's other sessions.
- Resetting a password by email removes every passkey, in case someone else added one.
- A passkey names a person. Their workspace is then found exactly as for a password.
- Starting a passkey sign-in is limited to 50 times in 15 minutes for each address. This limit is separate
  from the password limits. A successful sign-in does not count.
- Passkeys belong to one domain name, taken from `FRONTEND_URL`. When the domain changes, people sign in with
  their password and add new ones.

## Sessions

- Sessions are kept on the server. The browser holds only an HttpOnly, SameSite=Lax cookie.
- Cookies are `Secure` unless `SESSION_COOKIE_SECURE=false`, which is for local HTTP only.
- The session ID changes at sign-in.
- Changing a password in Settings needs the current one, and wrong ones count towards the sign-in
  limits. The person's other sessions end, and the session making the change gets a new ID.
- Resetting a password raises the person's credential version. Older sessions are ended at their next
  request.
- Changes need a CSRF token from `GET /api/v1/auth/csrf`.
- Only origins listed in `FRONTEND_ORIGINS` may call the API from another address.

## Keeping people's records apart

- The workspace comes from the signed-in session. It is never read from the request.
- Queries filter by workspace. A record in another workspace is reported as not found.
- Foreign keys include the workspace, so the database refuses links between workspaces.
- Integration tests cover access from another workspace.

## Consent and providers

- No institution is connected yet. Every request to a provider passes `ConsentAuthorizationService` first.
- The check covers the person, membership, workspace, provider, country, purpose, scope, end date and
  revocation, and reads them from the database every time.
- Verifying an identity never allows access to financial data. No consent allows moving money.
- Every refusal gives the same answer, so it does not reveal which check failed.
- People approve on the institution's own page. The `state` value works once, for ten minutes, for the person
  who started, and PKCE protects the exchange.
- Tokens and provider account IDs are encrypted with AES-256-GCM, tied to their row, with a key that is not in
  the database. They never appear in an answer, a log or the browser, and go when the permission ends.
- Provider notifications need a genuine, recent signature over the exact bytes, count once, and only mark that
  something is new. They cannot add or change a record.
- FINWATCH contacts only the hosts configured for a provider, whatever address an answer contains.
- Consent history cannot be edited. It is erased only when the person deletes their account.

## Protecting the records

- Requests that move money need an `Idempotency-Key`, so a retry cannot post twice.
- Triggers stop changes to posted entries and audit events.
- Account numbers are limited to the last four digits by both the API and the database.
- Bank passwords, PINs and one-time codes have no field and must never be collected.
- A statement file is read in the browser and is never uploaded. The server receives its transactions: the
  date, amount, direction and printed text of each line. It stores only the ticked ones, and a one-way hash
  of the printed text to recognise the line again.
- PDF statements are read by Mozilla's PDF.js in a separate worker, loaded only when a PDF is chosen.
- Deleting an account needs the password, and erases the person's records from the live database.
  Backups made earlier would still hold them.
- Email failures are logged by error type, without the address or the message.

## Secrets

- `.env` is ignored by Git. `.env.example` holds names and safe defaults only.
- Never put a secret in code, documentation, an issue or a commit message.
- Production should use a managed secret store. None is set up yet.

## Known gaps

These must be closed before a public release. [Production readiness](../development/production-readiness.md)
has the full review and the order of work.

1. A password on its own is still enough to sign in. There is no second step such as an authenticator app.
2. FINWATCH is not hosted yet, and nothing watches it for failures. The online setup adds HTTPS and
   daily backups, but the backups stay on the same server unless someone copies them.
3. Spring Boot, Vite and Vitest are behind their latest fixes.
4. The terms and privacy pages are drafts without a legal review.
5. People can see past sign-ins, but not a list of open sessions, and get no email about a new device.
6. No independent security test has been done.
7. Any signed-in member of a workspace has the same access. Roles are stored, but only personal
   workspaces with one owner can be created today.
8. Attempt limits are kept in memory, so a restart clears them. They assume one backend process.

## If a secret leaks

1. Replace it at its provider first. For Gmail, delete the app password and create another.
2. Update `.env` and recreate the backend with `docker compose up -d backend`.
3. Removing it from Git history is not enough by itself. Treat any committed secret as known.
