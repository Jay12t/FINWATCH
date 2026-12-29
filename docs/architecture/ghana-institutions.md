# Connecting to institutions in Ghana

What each institution offers today, checked on 26 December 2026 from public pages. Pages behind a sign-in
could not be read, so "not found" means that no public page shows it, not that it cannot exist.

**No institution here has a verified, public way for a customer to let FINWATCH read their account.** None
is marked as active, and FINWATCH shows each one as not connected.

## Findings

| Institution | Developer site | Sandbox | Account information | Status in FINWATCH |
|---|---|---|---|---|
| Ecobank Ghana | [Ecobank developer portal](https://apimuat-developer.ecobank.com) | Yes, after signing up as a partner | Balance, account and statement (up to 30 days) services exist. No step where a customer approves is described | `SANDBOX_AVAILABLE` |
| MTN MoMo | [MoMo developer portal](https://momodeveloper.mtn.com) | Yes, for payments | Balance of the business's own account only. No customer balance or history found | `REGISTERED` |
| Absa Bank Ghana | [Absa Access developer portal](https://developer.absa.africa) | Not readable without signing in | Not confirmed for Ghana | `REGISTERED` |
| Access Bank Ghana | [Access Bank developer portal](https://developer.accessbankplc.com), for the group | For wallet services, through an account manager | Not confirmed for Ghana | `REGISTERED` |
| Stanbic Bank Ghana | None for Ghana. [Standard Bank's](https://developer.standardbank.co.za) is South African | Not for Ghana | Not confirmed for Ghana | `REGISTERED` |
| GCB Bank | None found. G-Money opened to payment partners in [2020](https://www.myjoyonline.com/g-money-now-available-for-fintech-parters/) | Not found | Not found | `REGISTERED` |
| Zenith Bank Ghana | None found for accounts. GlobalPAY is for merchants | Not found | Not found | `REGISTERED` |
| Fidelity Bank Ghana | None found | Not found | Not found | `REGISTERED` |
| CalBank | None found | Not found | Not found | `REGISTERED` |
| Republic Bank Ghana | None found | Not found | Not found | `REGISTERED` |
| Consolidated Bank Ghana | None found | Not found | Not found | `REGISTERED` |
| Telecel Cash | None found. Payments go through aggregators | Not found | Not found | `REGISTERED` |
| AT Money | None found. Payments go through aggregators | Not found | Not found | `REGISTERED` |

### What the closest ones ask for

- **Ecobank.** A subscription key, a bearer token that lasts about five minutes, and an SHA-512 hash on each
  request. Limits exist, without numbers. Production needs acceptance tests and the bank's clearance. The
  request addresses and fields are visible only after signing up, so no adapter was written: it would have
  been guesswork. The services identify the partner, not the customer, so the bank must also confirm how a
  customer approves.
- **MTN MoMo.** A subscription key, an API user and a bearer token. Going live needs company documents, a
  signed contract and MTN's checks.
- **G-Money.** The 2020 article mentions a Bank of Ghana licence, a GCB account, a request letter and a proposal.

## Rules

- The Bank of Ghana published a [draft Open Banking Directive](https://www.bog.gov.gh/wp-content/uploads/2024/12/Draft-Open-Banking-Directive-for-Regulated-Financial-Institutions-201224.pdf) in December 2024. It would let licensed
  participants share data through one national platform, with consent for each data set, for at most a year,
  revocable at any time, and with the bank checking the customer. No final version was found.
- The [licence categories](https://www.bog.gov.gh/fintech-innovation/licence-categories/) include none for
  reading account information only. Which one FINWATCH needs, if any, is a question for the Bank of Ghana
  and a Ghanaian lawyer.
- The Data Protection Commission says organisations that handle personal data must register.

The design follows the draft where it can: consent per kind of data and per provider, 90 days without automatic
renewal, ending at once, encryption, and a history of access. This is not a claim of compliance.

## Aggregators

[Mono](https://mono.co/coverage) names Ghana without saying which institutions or services work there, and its
[documentation](https://docs.mono.co/docs/financial-data/coverage) lists only Nigerian banks for account data. An aggregator with a Ghana product would give one adapter for several
institutions, and FINWATCH already allows for that. Ask before relying on it.

## Moving an institution forward

Each step is a new migration that changes `country_institutions.integration_status`.

| Status | Use it when | What people see |
|---|---|---|
| `REGISTERED` | FINWATCH only knows the name | Not available yet |
| `IN_DEVELOPMENT` | An adapter is being written from the real documentation | Being built |
| `SANDBOX_AVAILABLE` | The institution offers a test place, and nothing more | Testing only |
| `PENDING_APPROVAL` | The adapter works and waits for the institution | Waiting for approval |
| `ACTIVE` | The contract is signed and production works | Ready to connect |
| `TEMPORARILY_UNAVAILABLE` | It is switched off for a while | Not working right now |

`ACTIVE` is never set by hand. FINWATCH shows it when a row in `provider_institutions` has the stage `PRODUCTION`, its
provider is enabled and people sign in on the institution's own page. It shows temporarily unavailable while the
adapter, its credentials or the token key is missing, or while the provider is failing or suspended.
