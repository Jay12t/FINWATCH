# Global identity verification and account connections

Milestone 1 (the country registry and mandatory country) and the consent foundation are built.
Milestones 2 to 4 below are a design. Interfaces exist for them, but no provider or connection does.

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
| `identity_audit_events` | Country choices and changes; verification events later |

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
- Tests use provider rows in a throwaway database. There is no simulated provider.

The Java code below is the original design. The interfaces in `providers` replace it where they differ:
they leave out authorisation, refresh and disconnecting until a real provider shows what is needed.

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

## Milestone 3: connecting providers

A new `connection` module.

```java
public interface FinancialDataProvider {
    String code();
    Set<Capability> capabilities();                  // callers check this before each operation
    List<Institution> discoverInstitutions(String countryCode);
    AuthorizationRedirect initiateAuthorization(AuthorizationRequest request);
    ProviderGrant completeAuthorization(AuthorizationCallback callback);
    List<ProviderAccount> retrieveAccounts(ProviderGrant grant);
    List<ProviderBalance> retrieveBalances(ProviderGrant grant);
    TransactionPage retrieveTransactions(ProviderGrant grant, String cursor);
    ProviderGrant refreshAuthorization(ProviderGrant grant);
    void revokeAuthorization(ProviderGrant grant);
}
```

- The redirect carries a single-use, short-lived `state` value bound to the session, plus PKCE where
  the provider supports it.
- Tokens are encrypted with AES-GCM, with the connection ID as associated data and a key held outside
  the database. They never appear in responses, logs or the browser.
- Disconnecting revokes at the provider first, then deletes the stored tokens.

## Milestone 4: choosing accounts and synchronising

- Discovered accounts are held apart from `financial_accounts` until the user approves each one.
- `linked_accounts` is unique on tenant, provider and provider account ID, so the same account cannot
  be connected twice.
- `imported_transactions` is unique on linked account and provider transaction ID, and references the
  posted transaction. That gives duplicate protection and keeps imports distinct from manual entries.
- Imports post through `LedgerPostingService`, like every other movement, in one database transaction
  with the import record.
- A synchronised balance is compared with the ledger, never added to it. A difference is shown to the
  user and corrected only by an explicit adjustment transaction.
- `sync_runs` records start, end, cursor, counts and a safe error code. Retries back off, and an
  expired authorisation stops them until the user reconnects.

## Account cards (display built; connected data comes with milestone 4)

A card is a view of a `financial_accounts` row. It has no table and no balance of its own, so an
account always has exactly one card and a card cannot disagree with the ledger.

- `AccountCard` is used on Overview, Accounts and account details. Every account today is manual, and
  its card says "Added by you".
- `financial_accounts.account_number_last4` (V9) is the only part of an account number FINWATCH keeps.
  The database and API reject anything longer.
- The component already draws connected accounts from its `connection` property: status, last update,
  available, ledger and pending amounts, and out-of-date warnings. No API supplies it yet.
- Milestone 4 adds `connection` to the account response, taken from `linked_accounts`. Approving a
  discovered account creates the account row, so its card appears without a separate step.
- The available balance and pending amount are provider reports for display. They are never posted to
  the ledger or added to a total.
- Refresh and disconnect controls arrive with the provider operations behind them.
- Revealing a full account number needs a fresh password check, fetches the number from the provider
  for that one response, records an audit event, and does not store the number.
- Institution logos need the owner's permission. Until then the card shows an icon for the account type.

## Decisions needed before milestone 2

1. Which provider to contract, for which country first. This sets the cost and the documents needed.
2. A reviewed privacy policy and terms. The current pages are drafts that no lawyer has checked.
3. A legal review for the first country, including how long data is kept.
