import { useEffect, useState } from "react";
import {
  getConsentTerms,
  listInstitutions,
  startConnection,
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
  /** Starts at this institution, to approve it again. */
  institutionCode?: string;
  onClose: () => void;
  onAddByHand: () => void;
  onImportStatement: () => void;
  /** Opens the institution's own page. */
  onLeave?: (address: string) => void;
}

export function ConnectDialog({
  institutionCode = "",
  onClose,
  onAddByHand,
  onImportStatement,
  onLeave = (address) => window.location.assign(address),
}: ConnectDialogProps) {
  const [institutions, setInstitutions] = useState<ConnectableInstitution[] | null>(null);
  const [terms, setTerms] = useState<ConsentTerms | null>(null);
  const [loadError, setLoadError] = useState("");
  const [search, setSearch] = useState("");
  const [code, setCode] = useState(institutionCode);
  const [open, setOpen] = useState(institutionCode !== "");
  const [allowed, setAllowed] = useState<Permission[]>(permissions.map(([permission]) => permission));

  useEffect(() => {
    let current = true;
    Promise.all([listInstitutions(), getConsentTerms()]).then(
      ([list, consentTerms]) => {
        if (!current) return;
        setInstitutions(list);
        setTerms(consentTerms);
      },
      (error: unknown) => {
        if (current) setLoadError(error instanceof Error ? error.message : "The list could not be loaded.");
      },
    );
    return () => {
      current = false;
    };
  }, []);

  const institution = institutions?.find((item) => item.code === code);
  const asked = allowed.filter((permission) => institution?.scopes.includes(permission));

  if (!open || !institution) {
    const wanted = search.trim().toLowerCase();
    const shown = (institutions ?? []).filter((item) => item.name.toLowerCase().includes(wanted));
    const none = institutions !== null && !institutions.some((item) => item.status === "ACTIVE");
    return (
      <FormDialog
        eyebrow="CONNECT"
        onClose={onClose}
        onSubmit={async () => setOpen(true)}
        page
        submitLabel="Next"
        title="Choose your bank or mobile money"
        validate={() => institution ? null : "Choose an institution first."}
      >
        <div className="connect-step transaction-form-wide">
          {loadError ? <p className="form-error-message" role="alert">{loadError}</p>
            : !institutions ? <Loading label="Loading institutions…" /> : (
              <>
                {none && (
                  <p className="connect-note">
                    None of these can be connected yet. You can still see where each one stands, add an account by
                    hand, or import a statement.
                  </p>
                )}
                <TextField
                  autoComplete="off"
                  id="connect-search"
                  label="Search"
                  onChange={(event) => setSearch(event.target.value)}
                  type="search"
                  value={search}
                />
                {(["BANK", "MOBILE_MONEY"] as const).map((kind) => {
                  const group = shown.filter((item) => item.kind === kind);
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
                {shown.length === 0 && <p className="connect-note">No institution matches that name.</p>}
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
      eyebrow="CONNECT"
      onBack={() => setOpen(false)}
      onClose={onClose}
      onSubmit={async () => onLeave(await startConnection(institution.code, asked, terms?.policyVersion ?? ""))}
      page
      submitLabel={`Continue to ${institution.name}`}
      title={`What may FINWATCH read from ${institution.name}?`}
      validate={() => null}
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
          <li>The permission ends after {terms?.lifetimeDays} days, or as soon as you disconnect.</li>
          <li>By continuing you agree to this use of your data under the <a href="/privacy" target="_blank">privacy policy</a>.</li>
        </ul>
      </div>
    </FormDialog>
  );
}

function StatusBadge({ status }: { status: IntegrationStatus }) {
  return (
    <span className={`connect-status${status === "ACTIVE" ? " connect-status-ready" : ""}`}>{statusLabels[status]}</span>
  );
}
