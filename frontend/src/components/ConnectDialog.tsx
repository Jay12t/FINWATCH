import { useEffect, useState, type ReactNode } from "react";
import {
  getConsentTerms,
  listConnectableCountries,
  listInstitutions,
  startConnection,
  type ConnectableCountry,
  type ConnectableInstitution,
  type ConsentTerms,
  type IntegrationStatus,
  type Permission,
} from "../api/connectionApi";
import { Button } from "./Button";
import { FormDialog } from "./FormDialog";
import { Icon } from "./Icon";
import { Loading } from "./Loading";
import { TextField } from "./TextField";

const statusLabels: Record<IntegrationStatus, string> = {
  REGISTERED: "Not available yet",
  IN_DEVELOPMENT: "Being built",
  SANDBOX_AVAILABLE: "Testing only",
  PENDING_APPROVAL: "Waiting for approval",
  ACTIVE: "Ready to connect",
  TEMPORARILY_UNAVAILABLE: "Not working right now",
};

const reasons: Record<Exclude<IntegrationStatus, "ACTIVE">, string> = {
  REGISTERED: "FINWATCH has no working connection to it. A connection needs the institution’s agreement first.",
  IN_DEVELOPMENT: "The connection is still being built.",
  SANDBOX_AVAILABLE: "It offers a place for developers to test with made-up data. Real accounts cannot be connected yet.",
  PENDING_APPROVAL: "The connection is built and waits for the institution’s approval.",
  TEMPORARILY_UNAVAILABLE: "The connection is not working at the moment. Try again later.",
};

const permissions: [Permission, string, string][] = [
  ["READ_ACCOUNTS", "Account details", "The name, type, currency and last 4 digits of your accounts."],
  ["READ_BALANCES", "Balances", "How much is in the accounts you choose."],
  ["READ_TRANSACTIONS", "Transactions", "Money in and out of the accounts you choose, for the last 90 days and from now on."],
];

interface ConnectDialogProps {
  /** The person's own country, or that of the institution to approve again. */
  countryCode?: string;
  /** Starts at this institution, to approve it again. */
  institutionCode?: string;
  onClose: () => void;
  onAddByHand: () => void;
  onImportStatement: () => void;
  /** Opens the institution's own page. */
  onLeave?: (address: string) => void;
}

export function ConnectDialog({
  countryCode = "",
  institutionCode = "",
  onClose,
  onAddByHand,
  onImportStatement,
  onLeave = (address) => window.location.assign(address),
}: ConnectDialogProps) {
  const [countries, setCountries] = useState<ConnectableCountry[] | null>(null);
  const [country, setCountry] = useState(countryCode);
  const [institutions, setInstitutions] = useState<ConnectableInstitution[] | null>(null);
  const [terms, setTerms] = useState<ConsentTerms | null>(null);
  const [loadError, setLoadError] = useState("");
  const [search, setSearch] = useState("");
  const [code, setCode] = useState(institutionCode);
  const [open, setOpen] = useState(institutionCode !== "");
  const [allowed, setAllowed] = useState<Permission[]>(permissions.map(([permission]) => permission));

  useEffect(() => {
    let current = true;
    // Without the countries, the person's own one still works.
    Promise.all([getConsentTerms(), listConnectableCountries().catch(() => [])]).then(
      ([consentTerms, list]) => {
        if (!current) return;
        setTerms(consentTerms);
        setCountries(list);
      },
      (error: unknown) => {
        if (current) setLoadError(error instanceof Error ? error.message : "The list could not be loaded.");
      },
    );
    return () => {
      current = false;
    };
  }, []);

  useEffect(() => {
    let current = true;
    setInstitutions(null);
    setLoadError("");
    listInstitutions(country).then(
      (list) => {
        if (current) setInstitutions(list);
      },
      (error: unknown) => {
        if (current) setLoadError(error instanceof Error ? error.message : "The list could not be loaded.");
      },
    );
    return () => {
      current = false;
    };
  }, [country]);

  function chooseCountry(next: string) {
    setCountry(next);
    setCode("");
    setSearch("");
  }

  const institution = institutions?.find((item) => item.code === code);
  const asked = allowed.filter((permission) => institution?.scopes.includes(permission));

  if (!open || !institution) {
    const wanted = search.trim().toLowerCase();
    const shown = (institutions ?? []).filter((item) => item.name.toLowerCase().includes(wanted));
    const countryChoice = countries && countries.length > 1
      ? <CountryChoice countries={countries} onChange={chooseCountry} value={country} /> : null;
    const somewhere = countries?.some((item) => item.connectable > 0);
    const here = institutions?.some((item) => item.status === "ACTIVE");
    if (countries && !loadError && !somewhere && !here && (institutions || country !== countryCode)) {
      return (
        <ComingSoon {...{ institutions, onAddByHand, onClose, onImportStatement }}>{countryChoice}</ComingSoon>
      );
    }
    return (
      <FormDialog
        eyebrow="STEP 1 OF 3"
        onClose={onClose}
        onSubmit={async () => setOpen(true)}
        page
        submitLabel="Next"
        title="Choose your bank or mobile money"
        validate={() => institution ? null : "Choose an institution first."}
      >
        <div className="connect-step transaction-form-wide">
          {countryChoice}
          {loadError ? <p className="form-error-message" role="alert">{loadError}</p>
            : !institutions || !countries ? <Loading label="Loading institutions…" /> : (
              <>
                <TextField
                  autoComplete="off"
                  id="connect-search"
                  label="Search"
                  onChange={(event) => setSearch(event.target.value)}
                  type="search"
                  value={search}
                />
                {(["BANK", "MOBILE_MONEY"] as const).map((kind) => {
                  // The ones that work today come first.
                  const group = shown.filter((item) => item.kind === kind)
                    .sort((one, other) => Number(other.status === "ACTIVE") - Number(one.status === "ACTIVE"));
                  return group.length > 0 && (
                    <fieldset className="connect-group" key={kind}>
                      <legend>{kind === "BANK" ? "Banks" : "Mobile money"}</legend>
                      {group.map((item) => (
                        <label className="connect-option" key={item.code}>
                          <input
                            checked={item.code === code}
                            name="institution"
                            onChange={() => setCode(item.code)}
                            type="radio"
                          />
                          <span>{item.name}</span>
                          <StatusBadge status={item.status} />
                        </label>
                      ))}
                    </fieldset>
                  );
                })}
                {shown.length === 0 && <p className="connect-note">{institutions.length === 0
                  ? "No bank or mobile money service is listed here yet." : "No institution matches that name."}</p>}
              </>
            )}
        </div>
      </FormDialog>
    );
  }

  if (institution.status !== "ACTIVE") {
    return (
      <FormDialog
        eyebrow="CONNECT"
        onBack={() => setOpen(false)}
        onClose={onClose}
        onSubmit={async () => onAddByHand()}
        page
        submitLabel="Add it by hand"
        title={institution.name}
        validate={() => null}
      >
        <div className="connect-step transaction-form-wide">
          <StatusBadge status={institution.status} />
          <p className="connect-lead">{institution.name} cannot be connected now.</p>
          <p className="connect-note">{reasons[institution.status]}</p>
          <p className="connect-note">Until then you can add the account yourself, or import a statement you downloaded.</p>
          <Button onClick={onImportStatement} type="button" variant="secondary">
            <Icon name="arrow-down" size={17} /> Import a statement
          </Button>
        </div>
      </FormDialog>
    );
  }

  return (
    <FormDialog
      eyebrow="STEP 2 OF 3"
      onBack={() => setOpen(false)}
      onClose={onClose}
      onSubmit={async () => onLeave(
        await startConnection(institution.code, asked, terms?.policyVersion ?? "", country))}
      page
      submitLabel={`Continue to ${institution.name}`}
      title={`What may FINWATCH read from ${institution.name}?`}
      validate={() => terms ? null : "The permission terms could not be loaded. Close this and try again."}
    >
      <div className="connect-step transaction-form-wide">
        {permissions.filter(([permission]) => institution.scopes.includes(permission)).map(([permission, name, detail]) => (
          <label className="connect-permission" key={permission}>
            <input
              checked={allowed.includes(permission)}
              disabled={permission === "READ_ACCOUNTS"}
              onChange={(event) => setAllowed(event.target.checked
                ? [...allowed, permission]
                : allowed.filter((item) => item !== permission))}
              type="checkbox"
            />
            <span>
              <strong>{name}{permission === "READ_ACCOUNTS" && " (always needed)"}</strong>
              <span>{detail}</span>
            </span>
          </label>
        ))}
        <ul className="connect-promises">
          <li>You sign in on {institution.name}’s own page. FINWATCH never asks for your password, PIN or one-time code.</li>
          <li>FINWATCH can only read. It cannot move your money.</li>
          {institution.providerName && institution.providerName !== institution.name && (
            <li>{institution.providerName} reads the data from {institution.name} and passes it to FINWATCH.</li>
          )}
          <li>You choose the accounts next. Nothing is read from the others.</li>
          <li>The permission ends after {terms?.lifetimeDays} days, or as soon as you disconnect.</li>
          <li>By continuing you agree to this use of your data under the <a href="/privacy" target="_blank">privacy policy</a>.</li>
        </ul>
      </div>
    </FormDialog>
  );
}

/** Shown while no institution works: what connecting will do, and how to bring records in today. */
function ComingSoon({ children, institutions, onAddByHand, onClose, onImportStatement }: {
  /** The choice of another country. */
  children: ReactNode;
  institutions: ConnectableInstitution[] | null;
} & Pick<ConnectDialogProps, "onAddByHand" | "onClose" | "onImportStatement">) {
  return (
    <FormDialog
      eyebrow="COMING SOON"
      onClose={onClose}
      onSubmit={async () => onImportStatement()}
      page
      submitLabel="Import a statement"
      title="Connect a bank or mobile money"
      validate={() => null}
    >
      <div className="connect-step connect-about transaction-form-wide">
        <p className="connect-lead">You cannot connect one yet. Here is what you can do today, and what is coming.</p>
        <section>
          <h3>Bring your records in now</h3>
          <ol>
            <li>Add your bank or mobile money account by hand, with its balance.</li>
            <li>Download a statement from your bank or mobile money provider, as a PDF, Excel or CSV file.</li>
            <li>In Transactions, tap Import statement and choose the file. You check every line before it is saved.</li>
          </ol>
          <Button onClick={onAddByHand} type="button" variant="secondary">
            <Icon name="plus" size={17} /> Add an account by hand
          </Button>
        </section>
        <section>
          <h3>What connecting will do</h3>
          <ul>
            <li>Bring in your balances and transactions for you, so you type less.</li>
            <li>Show each connected account beside the ones you added yourself.</li>
          </ul>
        </section>
        <section>
          <h3>What FINWATCH will be able to see</h3>
          <ul>{permissions.map(([permission, name, detail]) => (
            <li key={permission}><strong>{name}.</strong> {detail}</li>
          ))}</ul>
        </section>
        <section>
          <h3>How you stay in control</h3>
          <ul>
            <li>You will approve it on your bank or provider’s own page, and choose which accounts to share.</li>
            <li>FINWATCH will never ask for your bank password, PIN or one-time code.</li>
            <li>It will only read. It will not be able to move your money.</li>
            <li>You will be able to disconnect at any time.</li>
          </ul>
        </section>
        <section>
          <h3>Why it is not ready</h3>
          <p>
            Each bank and mobile money provider has to agree and give FINWATCH safe access first. That has not
            happened yet, so there is no date to promise.
          </p>
        </section>
        <details>
          <summary>Where each one stands</summary>
          {children}
          {institutions ? (
            <ul className="connect-standing">{institutions.map((item) => (
              <li key={item.code}><span>{item.name}</span><StatusBadge status={item.status} /></li>
            ))}</ul>
          ) : <Loading label="Loading institutions…" />}
        </details>
      </div>
    </FormDialog>
  );
}

function CountryChoice({ countries, onChange, value }: {
  countries: ConnectableCountry[];
  onChange: (code: string) => void;
  value: string;
}) {
  const listed = countries.some((item) => item.code === value);
  return (
    <div className="form-field">
      <label className="field-label" htmlFor="connect-country">Country of the bank</label>
      <select
        className="select-control"
        id="connect-country"
        onChange={(event) => onChange(event.target.value)}
        value={listed ? value : ""}
      >
        {!listed && <option disabled value="">Choose a country</option>}
        {countries.map((item) => <option key={item.code} value={item.code}>{item.name}</option>)}
      </select>
    </div>
  );
}

function StatusBadge({ status }: { status: IntegrationStatus }) {
  return (
    <span className={`connect-status${status === "ACTIVE" ? " connect-status-ready" : ""}`}>{statusLabels[status]}</span>
  );
}
