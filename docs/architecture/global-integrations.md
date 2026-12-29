# Global identity verification and account connections

The country registry, the consent foundation and the connection framework (milestones 3 and 4) are built.
Milestone 2, identity verification, is a design. **No institution is connected**: that needs an agreement with
one, and an adapter written from its own documentation. See [Ghana's institutions](ghana-institutions.md).

## Rules for every milestone

- Verifying an identity never grants access to financial data. The two modules do not call each other
  for authorisation, and an identity number is never accepted as proof of permission.
- FINWATCH never asks for online banking passwords, PINs, one-time codes or card security codes.
- Nothing is offered unless an adapter exists, it has credentials, and the registry enables it.
  Otherwise the API answers `UNAVAILABLE` and the page says so. There are no sandbox institutions
  in a real environment.
- The tenant and user come only from the session.
- No compliance claim is made. `countries.compliance_review_status` starts at `NOT_REVIEWED` and
  changes only after a real legal review.

## Milestone 1: country registry (built, migration V8)

| Table | Purpose |
|---|---|
| `countries` | 249 ISO 3166-1 entries: codes, dialling code, ISO 4217 currency, whether it can be chosen, and compliance settings |
| `country_identity_documents` | Document types per country. All disabled, all flagged for legal review |
| `integration_providers` | Known providers and their kind. Empty |
| `country_integration_providers` | Which provider serves which country. Empty |
| `identity_audit_events` | Country choices and changes, and sign-ins; verification events later |

- `users.country_code` (from V6) is reused and now references `countries`. V8 changes no user row.
- Registration requires a country, checked on the server. A saved country can be changed, not cleared.
- Users without a country are sent to the country step in the browser before any other page. The
  financial APIs do not reject them, because a missing country is not a security risk.
- A country's service is `AVAILABLE` only when the provider and its country row are both enabled.
- Country changes are data: update a row in a new migration, with no change to application code.
- Kosovo is absent because ISO 3166-1 does not assign it a code.

## Consent foundation (built, migration V11)

`consent` records what a person agreed to and decides whether one provider operation may happen now.
`providers` holds the interfaces. `providers` depends on `consent`, never the other way round.

| Purpose | Scopes | Lasts |
|---|---|---|
| `IDENTITY_VERIFICATION` | `VERIFY_IDENTITY` | 7 days |
| `FINANCIAL_DATA_ACCESS` | `READ_ACCOUNTS`, `READ_BALANCES`, `READ_TRANSACTIONS` | 90 days |

The number of days is a cautious starting point, not a legal rule. No purpose allows moving money.

- A consent is for one person, workspace, provider and purpose. Only one can be active at a time, and
  changing it means revoking it and agreeing again.
- It can be given only when the provider is enabled, has the right kind, and is offered in the person's
  country. No provider is enabled, so today every request to give consent is refused.
- The person must agree to the current privacy policy version, which is stored with the consent.
  Older consents stay valid until they end when that version changes.
- `ConsentAuthorizationService` reads the database for every operation. It checks the person,
  membership, workspace, provider, country, purpose, scope, end date and revocation. The person and
  workspace come from the session.
- It returns an `AuthorizedAccess`, which only it can create and every provider method requires.
  `ProviderGateway` is the way to call a provider and asks for a new one each time.
- Revoking stops the next operation. One already running is not interrupted, so work with many steps
  must check before each step.
- Tests use provider rows in a throwaway database, and a stand-in bank that exists only in the test code.

## Milestone 2: identity verification

A new `verification` module with the usual `api`, `application`, `domain` and `infrastructure` layers.

```java
public interface IdentityVerificationProvider {
    String code();                                   // matches integration_providers.code
    Set<String> supportedDocuments(String countryCode);
    StartedVerification start(VerificationRequest request);  // returns the provider's hosted page
    VerificationOutcome outcome(String providerReference);
    void delete(String providerReference);
}
```

- Documents are entered on the provider's hosted page. FINWATCH stores the provider reference, the
  document type, the status and timestamps, and not the document or its number.
- `identity_verifications`: `NOT_STARTED`, `PENDING`, `MANUAL_REVIEW`, `VERIFIED`, `REJECTED`,
  `EXPIRED`. The V6 status check on `users` lacks two of these and must be widened, or replaced by
  this table.
- Consent is already recorded by the consent foundation above.
- Changing country must expire a verification made for the previous one.
- Availability must also check that an adapter for the provider is present in the application.
- Webhooks: verify the signature over the raw body, reject old timestamps, store each event ID once.

## Milestones 3 and 4: connecting and reading accounts (built, migration V15)

`providers` holds the common interface, token encryption and the outgoing client. `connection` holds the
person's side: starting, approving, choosing accounts, updating and disconnecting.

### How a connection happens

1. The person picks an institution, by default in their own country. Only one with a working integration can go on.
2. They tick what FINWATCH may read. Each kind of data is a separate consent scope.
3. FINWATCH records a consent for that institution and opens its own page, where the person signs in and approves.
4. The institution sends them back to `/accounts/connected`. The page takes the answer out of the address and
   sends it to the API, which exchanges it for tokens and lists the accounts.
5. The person chooses which accounts to follow. Nothing is read from the others.
6. Each chosen account becomes a FINWATCH account that starts at the balance the institution reported, with up
   to 90 days of history. It can also join an account the person already has, whose balance then stays as it is.

### Rules

- The `state` value works once, for ten minutes, for the person who started. Only its hash is stored. PKCE is
  always sent.
- Tokens and the provider's account IDs are encrypted with AES-256-GCM and tied to their row. The key is in
  `FINWATCH_PROVIDER_TOKEN_KEYS`, and nothing can be connected without it. List a new key first and keep the
  old one after it to change keys.
- Consent is checked in the database before every request to a provider.
- Every line is stored in `external_transactions` first, and then matched. With no provider ID, equal ones on a day
  are told apart by counting. Pending ones wait until they are final.
- A line equal to a record of the same day on the same account is that record. Up to three days apart, the person
  decides. The rest is posted like an imported statement, once however often it is read.
- Money between two connected accounts is one transfer, not an expense and an income. Money that a bank gives back
  is not income. Unless both sides carry the same reference, the person decides.
- A line that waits for a decision counts nowhere. A line the institution changes or withdraws later changes nothing
  until the person agrees; then the record is reversed, never edited.
- Any amount, date or currency that does not make sense stops that account's update and changes nothing in it.
- The institution's balance is compared with the FINWATCH balance plus what is set aside in savings goals. It never
  replaces it, and a difference is never corrected silently.
- Disconnecting, or revoking the consent, ends access in FINWATCH at once, deletes the tokens and then tells the
  provider. If the provider does not answer, the history says so. Records already made stay.
- When a consent runs out, its tokens are deleted within about an hour. Approving again continues with the same
  accounts.
- Updates run when the person opens Accounts or asks for one, not in the background. A notification from a
  provider only marks that something is new.
- A person can have one open connection for each institution. One provider can serve several institutions, and an
  institution can have several providers. The preferred one that works is used, and a connection stays with it.

### Calling a provider

`ProviderHttpClient` sends requests only to the configured hosts, over HTTPS. It limits time and size, keeps to
the provider's rate limit, waits when told to, and repeats only reads. After five failures in a row it stops
for a minute, and the institution is shown as not working. These limits are counted on one server.

### Adding a real provider

1. Sign the agreement and get the institution's documentation and test credentials.
2. Write one class that implements `FinancialDataProvider`, following that documentation. Use
   `OAuth2Client` and `NotificationSignature` only if the institution works that way.
3. Give `ready()` a real answer: false until the credentials are set.
4. Set the addresses and credentials under `finwatch.providers.<code>` through the environment, and pass them
   to the backend in the Compose files. Never put them in Git.
5. Add a migration with rows in `integration_providers`, `country_integration_providers` and
   `provider_institutions`. Each has a stage, and only `PRODUCTION` with a link to the evidence can be connected.
6. Add a test class that extends `FinancialDataProviderContract`, and test it in the institution's sandbox,
   including refusal, expiry and disconnecting. Set `PRODUCTION` only after its approval for production.
7. Update the privacy policy first, because people must agree to the version that names this use.

## Account cards

A card is a view of a `financial_accounts` row. It has no table and no balance of its own, so an
account always has exactly one card and a card cannot disagree with the ledger.

- `AccountCard` is used on Overview, Accounts and account details. A manual account says "Added by you".
- `financial_accounts.account_number_last4` (V9) is the only part of an account number FINWATCH keeps.
  The database and API reject anything longer.
- On Accounts, a connected card shows its status, last update, available and ledger balance, and warnings when
  it is out of date. The page takes this from `GET /connections`. Overview shows the FINWATCH balance only.
- The available balance and pending amount are provider reports for display. They are never posted to
  the ledger or added to a total.
- Revealing a full account number needs a fresh password check, fetches the number from the provider
  for that one response, records an audit event, and does not store the number.
- Institution logos need the owner's permission. Until then the card shows an icon for the account type.

## Decisions needed before milestone 2

1. Which provider to contract, for which country first. This sets the cost and the documents needed.
2. A reviewed privacy policy and terms. The current pages are drafts that no lawyer has checked.
3. A legal review for the first country, including how long data is kept.
