# Financial connectivity: audit and design

Status: **phases 1, 2 and 4 are built and tested with made-up providers. No real provider can be connected.** The rest
is design. Researched on 27 December 2026. Sections 1 to 9 are the design as approved; the next one says what was built.

It builds on [Global identity verification and account connections](global-integrations.md) and
[Connecting to institutions in Ghana](ghana-institutions.md), which describe what exists now.

**In short**

- FINWATCH already has a provider-neutral connection framework. It needs extending, not replacing.
- No provider in this research is proven to give FINWATCH permitted, live account data in Ghana today.
- Mono is the closest candidate. Its public list names 10 banks and wallets in Ghana, but its documentation covers
  Nigeria only, and people type their banking login into Mono's window.
- The open questions are about agreements and law more than about code.

## What phases 1, 2 and 4 built

| Part | Where |
|---|---|
| Stages, evidence and sign-in type for each provider, and which providers serve an institution | V16, `JdbcCountryRepository` |
| One consent and one open connection for each institution | V16, `ConsentService`, `ConnectionService` |
| A page or a window, permanent IDs, saved positions and withdrawn lines | `FinancialDataProvider` |
| Every reported line and balance, apart from the ledger | V17, `ExternalLines` |
| Matching, transfers, reversals, corrections, review and the balance comparison | `Reconciliation` |
| Pages: country, bank, permission, accounts with joining, balance comparison and review | `ConnectDialog`, `ChooseAccountsDialog`, `ConnectionsPanel`, `ReviewPage` |
| Two different made-up providers that pass one contract | `providers/contract`, in the test code only |

It differs from the design here:

- `NEEDS_REVIEW` and `CORRECTED` are not statuses. A line keeps its status, and `review_reason` says why it waits.
- Two sides of a transfer are joined without asking only when both carry the same reference and neither is recorded
  yet. Equal amounts alone always go to review, because they can be a coincidence.
- After disconnecting, undecided lines are deleted and the text of the others is cleared **at once**, not after 90
  days. The line's hash, date, amount and link to the record stay, to avoid importing it twice.
- Provider line IDs are stored only as a hash, so there is nothing to encrypt.
- `linked_accounts` has no fingerprint. One open connection for each institution, and one linked account for each
  FINWATCH account, cover the known ways to follow an account twice. An account that two different institutions both
  report would not be noticed.
- A correction to a line that is already part of a transfer cannot be applied automatically. The person keeps the
  record or corrects it in Transfers.
- `GET /connections/{id}`, its activity list and `health` are not built. They belong with the background updates of
  phase 3.
- The permission step names the provider, but not its owner, because the registry does not hold one. Add it before a
  real provider is offered.
- A provider that opens a window instead of the bank's page cannot be started from the pages yet.
- Leaving out only one half of a possible transfer is allowed by the API, but not offered on the page.

## 1. Audit

### What can be reused as it is

| Part | What it does |
|---|---|
| `FinancialDataProvider` | One interface for all providers. No FINWATCH code sees a provider's own format |
| `ProviderGateway` | The only way to a provider. Checks consent in the database before every call |
| `consent` module | Consent per person, provider, purpose and scope. 90 days, no automatic renewal, unchangeable history |
| `TokenVault` | AES-256-GCM, tied to the row, with key rotation. Keys stay outside the database |
| `ProviderHttpClient` | Fixed hosts, HTTPS, time and size limits, rate limit, careful retries, a pause after repeated failures |
| `connection` module | Start, approve, choose accounts, update, reconnect, disconnect |
| Notifications | Checked by each provider's adapter, handled once, never trusted for amounts |
| Ledger | `StatementImportService` posts each imported line once, through the normal double-entry path |
| Country registry | 249 countries, institutions with a status, and which provider serves which country |
| Pages | Connect window, "Coming soon" page, connection panel with status, last update, refresh and disconnect |
| Tests | 21 connection tests with a stand-in bank that exists only in test code |

Sign-in, CSRF protection, workspace isolation, manual accounts and statement import need no change.

### What has to change

| # | Finding | Effect | Priority |
|---|---|---|---|
| 1 | Imported lines are not compared with ones typed by hand. The check exists for statements, but connections do not use it | The same purchase could count twice | Must |
| 2 | Moving money between two connected accounts is posted as an expense and an income | Totals would be wrong | Must |
| 3 | One person can have only one connection for each provider | A second bank through Mono is impossible | Must |
| 4 | An institution can have only one provider | No second provider, no fallback | Must |
| 5 | Choosing an account always creates a new FINWATCH account | Someone who already added that bank by hand gets it twice | Must |
| 6 | Pending lines are skipped, and later corrections or removals by the provider are not noticed | Records can stay wrong without a warning | Must |
| 7 | The provider's original data is not kept apart from the ledger | Hard to review or reconcile | Must |
| 8 | Approval must follow the OAuth pattern: a page, then a code, then tokens | Mono works differently: a window or link, then a permanent account ID, and no tokens | Must |
| 9 | Only institutions in the person's own country are listed | Someone with accounts in two countries cannot choose | Should |
| 10 | Updates run only when the person opens Accounts | No scheduled updates | Should |
| 11 | Both balances are shown, but nothing states whether they agree | The person has to work it out | Should |
| 12 | The registry has an on/off switch, not a stage or a record of evidence | Sandbox and live are too easy to confuse | Should |
| 13 | Provider health is kept in memory and is not recorded | No history of outages | Should |
| 14 | Loans and cards are not accepted from a provider | Money owed is missing | Later |

None of this affects anyone today, because no provider is enabled.

### Ecobank: not production-ready

- It is a **sandbox-only** adapter. The test gateway's address is fixed in the code, and it is off by default.
- It has never read an account. The token formula is not published, FINWATCH has no client credentials, and Ecobank's own
  sample token request answered with error 500 on 26 December 2026.
- It is not a `FinancialDataProvider`, so the app cannot offer it. It is on a separate branch and not online.
- Its services identify the partner, not the customer. No customer approval step is described, so it must not be
  offered even if the sandbox starts working.
- **Decision:** keep it as a test tool. Do not build the platform around it.

## 2. Target architecture

```text
 Connect page ── connection (api, application, domain, infrastructure)
                    │  uses: consent · country registry · account
                    ├── sync: queue, retries, health
                    ├── reconciliation: matching, review, balance check ── ledger (unchanged rules)
                    └── ProviderGateway ── FinancialDataProvider
                                              ├── mono        (one package for each provider)
                                              ├── <next provider>
                                              └── test provider (test code only)
```

It stays one application. `sync` and `reconciliation` are packages inside `connection`, not new services.

### The provider contract

| Operation | Today | Change |
|---|---|---|
| Describe itself | `ready`, `scopes` | Add `capabilities`: pending lines, corrections, notifications, available balance, history length, sign-in type, accounts per approval |
| Start approval | Returns the bank's page | Returns a page **or** settings for the provider's window |
| Finish approval | Code to tokens | Accepts a code, a reference or a genuine notification |
| Credentials | Access token needed | Also allows a permanent reference without a token |
| Read transactions | Pages of lines | Also reports changed and removed lines, and a saved position |
| Accounts, balance, refresh, revoke, notifications | Exist | No change |

Each adapter turns its provider's format into FINWATCH's models and passes one shared set of contract tests. Amounts in
pesewas or kobo are converted inside the adapter, with the currency checked.

### Sign-in type

Every provider is marked with how people approve:

| Type | Meaning | Offered? |
|---|---|---|
| `BANK_PAGE` | The person signs in on the bank's own page | Yes, after the other checks |
| `PROVIDER_PAGE` | The person types their bank login into the provider's window | **Not until you decide**, see section 9 |

FINWATCH itself never receives the login in either case.

## 3. Provider comparison

"Claimed" means the provider says so and nobody else confirms it. "Not stated" means no page that could be read says it.

### Summary

| Provider | Ghana account data | Other countries | How people sign in | Price found | Verdict |
|---|---|---|---|---|---|
| **Mono** | Listed, not proven | Nigeria documented. Kenya and South Africa listed | Login typed into Mono's window | Trial: 30 days, 5 accounts. Then ₦50,000 a month for up to 100 accounts | Ask first |
| **AfriLink** | Claimed, no bank named | Nigeria, Kenya, South Africa claimed | Login typed into AfriLink's window | ₦50,000 a month for live connections | Do not use yet |
| **Ecobank direct** | Sandbox only | Other Ecobank countries, not checked | No customer approval step found | Not stated | Test only |
| **MTN MoMo direct** | No history service found | Several | Consent service exists | Not stated | Not for this |
| **Plaid** | No | US, Canada, UK, EU | Not checked | Trial for US and Canadian teams only | Later |
| **Enable Banking** | No | About 30 in Europe | Bank's page | Quote only. Free for your own accounts | Best later choice for Europe |
| **Salt Edge** | Not stated | "Over 50", not listed | Not stated | Quote only | Later |
| **TrueLayer** | No evidence | Not stated | Not stated | Could not be read | Not assessed |
| **Stitch** | No | South Africa | Not applicable | Not applicable | Payments only |
| **Okra** | No | Nigeria | Not applicable | Not applicable | Closed in 2025 |

### Mono

- **Coverage.** Its [documentation](https://docs.mono.co/docs/coverage) (October 2026) says "30+ financial institutions in Nigeria".
  Its [public list](https://api.withmono.com/v3/institutions), read on 27 December 2026, marks these for "Financial Data":

  | Country | Entries with a bank or wallet login | Which |
  |---|---|---|
  | Ghana | 12 | Stanbic, GTBank, Ecobank, Fidelity, Standard Chartered, CalBank, First Bank, FNB, MTN MoMo, AirtelTigo, and the payment companies Flutterwave and Paystack |
  | Kenya | 7 | M-Pesa, NCBA, KCB, Co-operative, Absa, Stanbic, Equity |
  | South Africa | 7 | Standard Bank, Absa, FNB, Capitec, Bidvest, Nedbank, TymeBank |
  | Nigeria | 52 | Major banks and wallets. Another 291 use an account number only |

- **Why the list is not proof.** It has no live or test status. It still includes Heritage Bank, whose licence the Central
  Bank of Nigeria [revoked in June 2024](https://www.cbn.gov.ng/Out/2024/CCD/CBN%20Press%20Release%20Heritage%20030624.pdf). Its price page offers Nigeria only.
- **Missing in Ghana's list:** GCB, Absa, Access, Zenith, Consolidated, Republic, UBA and Telecel Cash.
- **Sign-in.** Its [help page](https://support.mono.co/en/articles/6271828-how-to-link-your-bank-account-using-mono) tells people to enter their banking credentials, and sometimes a one-time password, in
  Mono's window. It says the app never receives them.
- **Data.** Account details, one balance and transactions with an ID. No separate available balance or pending mark found.
- **Technical.** A [code becomes a permanent account ID](https://docs.mono.co/docs/financial-data/integration-guide), with no tokens. Notifications carry a
  [shared secret](https://docs.mono.co/docs/financial-data/webhook-introduction), not a signature, so they may only trigger a fresh read. [Fresh reads](https://docs.mono.co/docs/financial-data/realtime-data) are limited to one every five minutes per
  account and cost [₦100 each](https://mono.co/pricing).
- **Going live.** A business account and [compliance documents](https://docs.mono.co/docs/go-live). The linked guide is for businesses in Nigeria. Whether a Ghanaian
  business qualifies is not stated.
- **Owner.** Flutterwave [bought it in January 2026](https://techcrunch.com/2026/01/05/flutterwave-buys-nigerias-mono-in-rare-african-fintech-exit) and says it stays independent.

### AfriLink

- Its [website](https://afrilink.io/) says "Live" in Ghana and "200+ financial institutions". No Ghana bank is named there, the documentation page showed
  no text, and the About, Contact and Privacy links lead nowhere.
- Its [terms](https://afrilink.io/legal) name AfriLink Inc. in Minneapolis, limit liability to the last 12 months' fees or US$100, and allow ending
  service without notice. No licence in Ghana is mentioned, and no independent review was found.
- The free plan uses made-up data. Balances, HMAC-signed notifications and 12 months of history are claimed.
- **Needed before considering it:** a company registration, a named list of live Ghana banks, each bank's permission, a
  security report and a customer to speak to.

### Others

- **MTN MoMo.** MTN describes a [consent service](https://momoapi.mtn.com/content/html_widgets/i5xpi.html). No public page shows customers sharing their history through it.
- **Plaid.** Mature: [changed and removed lines](https://plaid.com/docs/transactions/) are reported and [notifications are signed](https://plaid.com/docs/api/webhooks/webhook-verification/). The [trial](https://plaid.com/pricing/) covers 10
  connections for US and Canadian teams. The UK and EU need a custom contract.
- **Enable Banking.** People approve [on the bank's page](https://enablebanking.com/docs/api/reference/), mostly for up to 180 days. A company needs a contract and checks. A free
  mode serves only [accounts you link yourself](https://enablebanking.com/docs/api/linked-accounts/). It fits FINWATCH's present design best.
- **Salt Edge.** Its [partner programme](https://www.saltedge.com/products/account_information/partner_program) says no licence of your own is needed for EU banks. African coverage is not stated.
- **GoCardless Bank Account Data.** Reported as [closed to new customers](https://www.openbankingtracker.com/guides/free-open-banking-apis).

### Provider registry

| Stage | Meaning | Can people connect? |
|---|---|---|
| `UNSUPPORTED` | Known, no account data | No |
| `RESEARCH` | Claims collected, not checked | No |
| `SANDBOX` | Made-up data works | No |
| `UAT` | The provider's own trial with FINWATCH | No |
| `PRODUCTION` | Agreement signed, checked with a real account | Yes |
| `SUSPENDED` | Switched off for a while | No, shown as temporarily unavailable |

Each provider and institution pair has its own stage, with a link to the evidence and the date it was checked. The API
decides whether something can be connected. A page cannot override it.

## 4. Database proposal

No table is replaced, and no money moves out of the existing ledger. All changes are new migrations.

| Model in the brief | Table | State |
|---|---|---|
| Financial institution | `country_institutions` | Exists |
| Provider | `integration_providers` | Add `stage`, `sign_in_type`, `evidence_url`, `checked_on` |
| Which provider serves which institution | `provider_institutions` | **New**. Stage, provider's own reference, preference, evidence |
| Provider connection | `provider_connections` | Change the unique rule to one open connection per institution |
| Consent record | `consents` | Add the institution, so each bank has its own consent |
| External account | `linked_accounts` | Add a keyed fingerprint, to notice the same account twice |
| External balance | `external_balances` | **New**. Each report: current, available, time. Kept 13 months |
| External transaction | `external_transactions` | **New**. See below |
| Synchronisation job | `sync_jobs` | **New**. Due time, attempts, lease, next try |
| Synchronisation event | `provider_connection_events` | Exists. Add the new event types |

**`external_transactions`** holds the provider's ID, amount, currency, booking date, description, status, the content
fingerprint, first and last seen, and a link to the ledger transaction when one exists.

| Status | Meaning |
|---|---|
| `PENDING` | Not final. Shown, never posted |
| `NEW` | Final, waiting to be matched |
| `POSTED` | Recorded in the ledger once |
| `MATCHED` | The same as something the person had already recorded |
| `TRANSFER` | One side of a move between the person's own accounts |
| `NEEDS_REVIEW` | Uncertain. The person decides |
| `CORRECTED`, `REMOVED` | The provider changed or withdrew it |
| `IGNORED` | The person said it should not count |

- Unique by linked account and provider ID, or by content fingerprint and count when there is no ID.
- Provider IDs that may contain account numbers stay encrypted, with a keyed fingerprint for searching.
- Every table has the workspace in its keys, and goes when the person deletes their FINWATCH account.

## 5. API proposal

Existing addresses keep working. All need a signed-in person. All changes need the CSRF token.

| Address | State | Purpose |
|---|---|---|
| `GET /connections/institutions?country=GH` | Add `country` | Institutions with an honest status, the reason, and the sign-in type |
| `GET /connections/countries` | New | Countries, and how many institutions can really be connected |
| `POST /connections` | Extend | Record consent, start. Returns a page or window settings |
| `POST /connections/authorization` | Extend | Finish, with a code or a reference |
| `GET /connections`, `GET /connections/{id}` | Extend | Status, health, last successful update, balances, reconciliation |
| `PUT /connections/{id}/accounts` | Extend | For each account: follow as new, **join to an account I already have**, or leave out |
| `POST /connections/{id}/update` | Exists | Ask for an update. Returns `202` once updates run in the background |
| `DELETE /connections/{id}` | Exists | Disconnect |
| `GET /connections/{id}/activity` | New | What was read, and when |
| `GET /connections/review` | New | Lines that need a decision |
| `POST /connections/review/{id}` | New | Same as this one, a transfer, new, or ignore |
| `POST /provider-notifications/{provider}` | Exists | Public, checked, handled once |

```json
{
  "institution": "Example Bank",
  "status": "ACTIVE",
  "health": "WORKING",
  "lastSuccessfulUpdate": "2027-02-01T08:00:00Z",
  "accounts": [{
    "name": "Current account",
    "currency": "GHS",
    "providerBalance": "1250.00",
    "availableBalance": "1200.00",
    "finwatchBalance": "1240.00",
    "difference": "10.00",
    "reconciliation": "DIFFERENT",
    "waitingForReview": 1
  }]
}
```

`health` is `WORKING`, `DELAYED`, `NEEDS_APPROVAL` or `UNAVAILABLE`.

## 6. Ledger and reconciliation

1. **Store** every line in `external_transactions` first. Nothing is posted yet.
2. **Wait** while it is pending.
3. **Match** against records on the same account, with the same direction and amount, up to three days apart. One clear
   match with the same date is marked `MATCHED`. Anything less certain goes to review.
4. **Find transfers.** Money out of one connected account and the same amount into another, in the same currency within
   three days, is suggested as a transfer. A clear pair is posted as one transfer, never as income and expense.
5. **Post** the rest through `StatementImportService`, which already prevents posting twice.
6. **Compare balances.**

| Reconciliation | Meaning |
|---|---|
| `AGREES` | Same as the provider's balance |
| `WAITING` | The difference equals the pending or unreviewed lines |
| `DIFFERENT` | Unexplained. Shown, never corrected silently |
| `UNKNOWN` | No balance was given, or it is too old |

- A balance report never creates income, an expense or an adjustment. The one exception stays as today: the opening
  balance when a **new** account is first followed. Joining an existing account never changes its balance.
- **Corrections.** A changed or removed line that was posted is reversed and, if needed, posted again, after the person
  agrees. Posted records are never edited.
- **Reversals by the bank** arrive as a new line in the other direction. They are suggested as a pair, not as income.
- Missing amount, date or currency stops that account's update and changes nothing, as today.

## 7. Security, consent and data

| Requirement | Design |
|---|---|
| Never ask for passwords, PINs, codes or CVVs | FINWATCH has no field for them. No operation in the contract accepts them |
| Identity is not permission | `IDENTITY_VERIFICATION` and `FINANCIAL_DATA_ACCESS` stay separate. An ID number never opens an account |
| Informed consent | One screen names the bank, the provider, its owner, the sign-in type, the data, the 90 days and how to stop |
| Encryption | Tokens, account references and fingerprints use keys kept outside the database |
| Secrets | On the server only. Never in the page, logs, Git or the database in readable form |
| Isolation | The workspace comes from the session and is part of every key |
| Background updates | A job acts for one connection only, and consent is checked again before every call |
| Notifications | Checked, handled once, and only trigger a fresh read |
| Audit | Start, approval, choice, updates, failures, corrections and ending. Never amounts or tokens |

| Data | Kept |
|---|---|
| Tokens and references for access | Until disconnected or expired, then deleted at once |
| Pending lines that never became final | 30 days |
| Provider balance reports | 13 months |
| External lines after disconnecting | Reduced to a fingerprint after 90 days, to avoid importing twice |
| Posted records | The person's own. Kept until they delete them or their FINWATCH account |
| Consent and audit history | While the FINWATCH account exists |

These periods are starting proposals, not legal advice. The Terms say today that FINWATCH does not "connect to your bank", so they and the
Privacy Policy must change **before** any connection is offered.

### Rules in Ghana

The Bank of Ghana's [draft directive](https://www.bog.gov.gh/wp-content/uploads/2024/12/Draft-Open-Banking-Directive-for-Regulated-Financial-Institutions-201224.pdf) (December 2024) would:

- share data between **institutions licensed by the Bank**, or approved by it, through one national platform, OpenDX;
- need consent for each data set, for at most a year, without automatic renewal and revocable at any time;
- need security incidents to be reported within 24 hours.

A news site reports a [new consultation](https://africafintechnetwork.com/bank-of-ghana-proposes-open-banking-framework-to-spur-financial-innovation/) in October and November 2026. No final version was found. As drafted, FINWATCH would need
approval, or a licensed partner. Whether typing a login into a provider's window is acceptable was not found in the
searches of the draft, so it must be asked.

## 8. Migration and phases

### Database migrations

The next free number is V16. The same number must not be used on two branches.

1. Back up, and test on a copy with realistic records.
2. **Add** new tables and columns. Old code keeps working.
3. **Widen** the rules for consents and connections. Both tables should be empty online; this is checked first, and the
   migration stops if it is not so.
4. Put the new code online with every provider switched off.
5. Never edit V1 to V15. To undo, switch the provider off and go back to the earlier version. The additions can stay.

### Phases

| Phase | Work | Needs from outside | Finished when |
|---|---|---|---|
| 0 | Questions to Mono, the Bank of Ghana and a lawyer | Answers | Written answers are saved as evidence |
| 1 | Provider registry, several providers and countries, wider contract | Nothing | Two different test providers pass the same contract tests |
| 2 | External records, matching, transfers, review, reconciliation | Nothing | No test case counts money twice |
| 3 | Background updates, retries, health | Nothing | Outages and restarts lose and repeat nothing |
| 4 | Connect pages: country, bank, consent, accounts, review | Nothing | Works on phone and computer, light and dark |
| 5 | First real adapter, sandbox only | Sandbox keys | Contract tests pass with the provider's test data |
| 6 | Trial with your own account | Agreement, policy changes, your yes | A month of matching balances |
| 7 | A few invited people | Legal answer, budget | You decide |

Phases 1 to 4 improve statement import too, because matching and transfers use the same records. Phase 2 has the most
value even if no provider is ever signed.

### Tests

| Area in the brief | Where |
|---|---|
| Several providers and countries, provider refusals, expired tokens | Phase 1, contract tests |
| Consent ending, duplicate accounts, workspace isolation, false notifications | Phases 1 and 2 |
| Duplicate lines, missing balances, currencies, reconciliation, manual against imported | Phase 2 |
| Outages, retries, two updates at once, restarts | Phase 3 |

Every phase also runs the full existing suite and the 20,000-transaction speed test.

## 9. Risks, costs and decisions

| Risk | Answer |
|---|---|
| A login typed into a provider's window may break a bank's terms, and teaches people a dangerous habit | Decision 1. Ask the banks and the regulator |
| Ghana coverage is listed but does not work | Test each bank before showing it |
| FINWATCH may need a licence or a licensed partner | Ask before phase 6 |
| The first provider closes or changes price, as Okra did | A second adapter, and statement import always works |
| Scheduled reads cost money | One planned read a day at most, with a monthly limit |
| Money counted twice | Phase 2 comes before any real provider |
| The 1 GB server is too small for background work | One small queue and one worker. Measure in phase 3 |
| Two developments at once, reports and connections | Finish one stage before starting the next |

**Costs found.** Phases 1 to 4 need no paid service. Mono: free sandbox, a 30-day trial, then ₦50,000 a month for up to 100
accounts, and ₦100 for each forced refresh. Example: 20 accounts refreshed once a day for 30 days is ₦60,000 more. Legal advice, Data
Protection Commission registration and any licence are not priced here.

### Decisions for you

1. **May people type their bank login into a provider's window?** Recommended: not for now. It is not FINWATCH's own form, but
   it goes against the spirit of "never request bank passwords or PINs". This rules out Mono until it offers another way
   or you decide otherwise.
2. **Ask Mono the questions below?** Recommended: yes. It costs nothing.
3. **Order of work.** Recommended: finish the new Reports pages first, then phases 1 and 2.
4. **Green.** The brief says `#C6F000`. The design keeps `#C5FF45`, as decided earlier.

### Questions for Mono

1. Which Ghana banks and wallets work live for account data today, and since when?
2. Do you have each institution's permission, and under which Bank of Ghana approval?
3. Can people approve on their bank's own page, without typing a login or PIN into your window?
4. Can a business registered in Ghana go live, and with which documents?
5. What does Ghana cost, and can it be paid in cedis?
6. Do you report available balance, pending lines, corrections and removals?
7. How long does access last, and how does a person end it with you directly?
8. Where is the data kept, for how long, and is there a security report?
9. Can notifications be signed?
