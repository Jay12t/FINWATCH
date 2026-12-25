import { useCallback, useEffect, useState, type FormEvent } from "react";
import {
  archiveAccount,
  createAccount,
  listAccounts,
  setAccountStatus,
  setAccountTracking,
  updateAccount,
  type AccountClass,
  type AccountDetailsInput,
  type AccountStatus,
  type AccountType,
  type CreateAccountInput,
  type FinancialAccount,
} from "../api/accountApi";
import { ApiError } from "../api/client";
import { formatMoney, isZeroMoney, validOpeningBalance } from "../utils/money";
import { AccountDetailsCard } from "./AccountDetailsCard";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { TextField } from "./TextField";

const accountTypes: { value: AccountType; label: string }[] = [
  { value: "BANK", label: "Bank account" },
  { value: "MOBILE_MONEY", label: "Mobile money" },
  { value: "CASH_WALLET", label: "Cash wallet" },
  { value: "SAVINGS", label: "Savings account" },
  { value: "INVESTMENT", label: "Investment account" },
  { value: "CRYPTOCURRENCY", label: "Cryptocurrency account" },
];

function messageFrom(error: unknown): string {
  if (error instanceof ApiError) return error.message;
  if (error instanceof Error) return error.message;
  return "FINWATCH could not complete this account action. Try again.";
}

export function AccountsPage() {
  const [accounts, setAccounts] = useState<FinancialAccount[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [actionError, setActionError] = useState("");
  const [notice, setNotice] = useState("");
  const [editing, setEditing] = useState<FinancialAccount | null>(null);
  const [details, setDetails] = useState<FinancialAccount | null>(null);
  const [creating, setCreating] = useState(false);
  const [busyAccountId, setBusyAccountId] = useState("");

  const reload = useCallback(async () => {
    setLoading(true);
    setLoadError("");
    try {
      setAccounts(await listAccounts());
    } catch (error) {
      setLoadError(messageFrom(error));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void reload();
  }, [reload]);

  async function saveAccount(input: CreateAccountInput | AccountDetailsInput) {
    setActionError("");
    try {
      if (creating && "currentBalance" in input) {
        await createAccount(input);
        setNotice("Account added.");
      } else if (editing && !("currentBalance" in input)) {
        await updateAccount(editing.id, input);
        setNotice("Account details updated.");
      } else {
        throw new Error("Account form state changed. Reopen the form and try again.");
      }
      setCreating(false);
      setEditing(null);
      await reload();
    } catch (error) {
      setActionError(messageFrom(error));
      throw error;
    }
  }

  async function changeAccount(
    account: FinancialAccount,
    action: () => Promise<FinancialAccount | void>,
    successMessage: string,
  ) {
    setBusyAccountId(account.id);
    setActionError("");
    setNotice("");
    try {
      const updated = await action();
      if (updated) {
        setAccounts((current) => current.map((item) => item.id === updated.id ? updated : item));
      } else {
        await reload();
      }
      setNotice(successMessage);
    } catch (error) {
      setActionError(messageFrom(error));
    } finally {
      setBusyAccountId("");
    }
  }

  function confirmArchive(account: FinancialAccount) {
    if (!isZeroMoney(account.currentBalance)) return;
    if (!window.confirm(`Archive “${account.name}”? This hides the account from the active list; it does not erase its history.`)) return;
    void changeAccount(account, () => archiveAccount(account.id), "Account archived.");
  }

  return (
    <section className="accounts-page" aria-label="Financial accounts">
      <div className="accounts-toolbar">
        <div>
          <p className="page-eyebrow">YOUR FINANCIAL ACCOUNTS</p>
          <h2 className="accounts-heading">Accounts</h2>
          <p className="accounts-description">Manually recorded accounts are kept separate by currency.</p>
        </div>
        <Button onClick={() => {
          setActionError("");
          setNotice("");
          setCreating(true);
          setEditing(null);
        }}>
          <Icon name="plus" size={17} /> Add account
        </Button>
      </div>

      {actionError && !creating && !editing && <p className="accounts-message accounts-error" role="alert">{actionError}</p>}
      {notice && <p className="accounts-message accounts-success" role="status">{notice}</p>}
      {loading ? (
        <div className="accounts-loading" role="status">Loading your accounts…</div>
      ) : loadError ? (
        <div className="accounts-load-error" role="alert">
          <p>{loadError}</p>
          <Button onClick={() => void reload()} variant="secondary">Try again</Button>
        </div>
      ) : accounts.length === 0 ? (
        <EmptyState
          title="No accounts yet"
          description="Add a bank, mobile money, cash, savings, investment or cryptocurrency account to start organizing your own financial information. No provider connection is required."
          kind="Accounts"
        >
          <Button onClick={() => setCreating(true)}><Icon name="plus" size={17} /> Add your first account</Button>
        </EmptyState>
      ) : (
        <div className="account-grid">
          {accounts.map((account) => (
            <article className="account-card surface-card" key={account.id}>
              <div className="account-card-heading">
                <span className="account-type-icon" aria-hidden="true">
                  <Icon name={iconForAccount(account.type)} size={19} />
                </span>
                <div className="account-name-block">
                  <h3>{account.name}</h3>
                  <p>{accountTypeLabel(account.type)}{account.providerName ? ` · ${account.providerName}` : ""}</p>
                </div>
                <span className={`account-status account-status-${account.status.toLowerCase()}`}>
                  {statusLabel(account.status)}
                </span>
              </div>
              <p className="account-balance-label">CURRENT BALANCE</p>
              <p className="account-balance">{formatMoney(account.currentBalance, account.currency)}</p>
              <div className="account-meta">
                <span>{account.accountClass === "ASSET" ? "Asset" : "Liability"} · {account.currency}</span>
                <span className={account.includeInTracking ? "tracking-enabled" : ""}>
                  {account.includeInTracking ? "Included in tracking" : "Excluded from tracking"}
                </span>
              </div>
              <div className="account-actions">
                <Button
                  onClick={() => setDetails(account)}
                  type="button"
                >
                  Details
                </Button>
                <Button
                  onClick={() => {
                    setActionError("");
                    setNotice("");
                    setEditing(account);
                    setCreating(false);
                  }}
                  type="button"
                  variant="secondary"
                >
                  Edit
                </Button>
                <Button
                  disabled={busyAccountId === account.id || account.status === "ARCHIVED"}
                  onClick={() => void changeAccount(
                    account,
                    () => setAccountStatus(account.id, account.status === "ACTIVE" ? "INACTIVE" : "ACTIVE"),
                    account.status === "ACTIVE" ? "Account deactivated." : "Account activated.",
                  )}
                  type="button"
                  variant="secondary"
                >
                  {account.status === "ACTIVE" ? "Deactivate" : "Activate"}
                </Button>
                <Button
                  disabled={busyAccountId === account.id || account.status === "ARCHIVED"}
                  onClick={() => void changeAccount(
                    account,
                    () => setAccountTracking(account.id, !account.includeInTracking),
                    account.includeInTracking ? "Account excluded from tracking." : "Account included in tracking.",
                  )}
                  type="button"
                  variant="quiet"
                >
                  {account.includeInTracking ? "Exclude" : "Include"}
                </Button>
                {account.status !== "ARCHIVED" && (
                  <Button
                    disabled={busyAccountId === account.id || !isZeroMoney(account.currentBalance)}
                    onClick={() => confirmArchive(account)}
                    title={isZeroMoney(account.currentBalance) ? "Archive account" : "Only zero-balance accounts can be archived"}
                    type="button"
                    variant="quiet"
                  >
                    Archive
                  </Button>
                )}
              </div>
            </article>
          ))}
        </div>
      )}

      {(creating || editing) && (
        <AccountForm
          account={editing}
          onClose={() => {
            setCreating(false);
            setEditing(null);
            setActionError("");
          }}
          onSave={saveAccount}
        />
      )}
      {details && (
        <AccountDetailsCard account={details} onClose={() => setDetails(null)} />
      )}
    </section>
  );
}

interface AccountFormProps {
  account: FinancialAccount | null;
  onClose: () => void;
  onSave: (input: CreateAccountInput | AccountDetailsInput) => Promise<void>;
}

function AccountForm({ account, onClose, onSave }: AccountFormProps) {
  const [name, setName] = useState(account?.name ?? "");
  const [type, setType] = useState<AccountType>(account?.type ?? "BANK");
  const [accountClass, setAccountClass] = useState<AccountClass>(account?.accountClass ?? "ASSET");
  const [providerName, setProviderName] = useState(account?.providerName ?? "");
  const [currency, setCurrency] = useState(account?.currency ?? "");
  const [currentBalance, setCurrentBalance] = useState("");
  const [includeInTracking, setIncludeInTracking] = useState(true);
  const [formError, setFormError] = useState("");
  const [saving, setSaving] = useState(false);
  const isNew = account === null;

  useEffect(() => {
    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === "Escape" && !saving) onClose();
    }
    window.addEventListener("keydown", closeOnEscape);
    return () => window.removeEventListener("keydown", closeOnEscape);
  }, [onClose, saving]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setFormError("");
    if (!name.trim()) {
      setFormError("Enter an account name.");
      return;
    }
    if (!/^[A-Z]{3}$/.test(currency.trim().toUpperCase())) {
      setFormError("Enter a three-letter currency code, such as USD or GHS.");
      return;
    }
    if (isNew && !validOpeningBalance(currentBalance.trim())) {
      setFormError("Enter a valid balance with up to 16 integer and 8 fractional digits.");
      return;
    }

    const details: AccountDetailsInput = {
      name: name.trim(),
      type,
      accountClass,
      providerName: providerName.trim(),
      currency: currency.trim().toUpperCase(),
    };
    const input: CreateAccountInput | AccountDetailsInput = isNew
      ? { ...details, currentBalance: currentBalance.trim(), includeInTracking }
      : details;
    setSaving(true);
    try {
      await onSave(input);
    } catch (error) {
      setFormError(messageFrom(error));
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="account-form-backdrop" onMouseDown={(event) => {
      if (event.target === event.currentTarget && !saving) onClose();
    }}>
      <section
        aria-labelledby="account-form-title"
        aria-modal="true"
        className="account-form-dialog surface-card"
        role="dialog"
      >
        <div className="account-form-heading">
          <div>
            <p className="page-eyebrow">{isNew ? "NEW ACCOUNT" : "ACCOUNT DETAILS"}</p>
            <h2 id="account-form-title">{isNew ? "Add an account" : "Edit account"}</h2>
          </div>
          <Button aria-label="Close account form" disabled={saving} onClick={onClose} type="button" variant="quiet">
            <Icon name="x" size={20} />
          </Button>
        </div>
        <form className="account-form" onSubmit={submit} noValidate>
          <TextField
            autoComplete="off"
            autoFocus
            id="account-name"
            label="Account name"
            maxLength={100}
            onChange={(event) => setName(event.target.value)}
            required
            value={name}
          />
          <div className="form-field">
            <label className="field-label" htmlFor="account-type">Account type</label>
            <select className="select-control" id="account-type" onChange={(event) => setType(event.target.value as AccountType)} value={type}>
              {accountTypes.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
            </select>
          </div>
          <div className="form-field">
            <label className="field-label" htmlFor="account-class">Classification</label>
            <select className="select-control" id="account-class" onChange={(event) => setAccountClass(event.target.value as AccountClass)} value={accountClass}>
              <option value="ASSET">Asset</option>
              <option value="LIABILITY">Liability</option>
            </select>
          </div>
          <TextField
            autoComplete="organization"
            id="account-provider"
            label="Bank or provider (optional)"
            maxLength={120}
            onChange={(event) => setProviderName(event.target.value)}
            value={providerName}
          />
          <TextField
            autoComplete="off"
            id="account-currency"
            label="Currency code"
            maxLength={3}
            onChange={(event) => setCurrency(event.target.value.toUpperCase())}
            placeholder="e.g. GHS"
            required
            value={currency}
          />
          {isNew && (
            <>
              <TextField
                autoComplete="off"
                id="account-opening-balance"
                inputMode="decimal"
                label="Current balance"
                onChange={(event) => setCurrentBalance(event.target.value)}
                placeholder="0.00"
                required
                value={currentBalance}
              />
              <label className="tracking-toggle">
                <input
                  checked={includeInTracking}
                  onChange={(event) => setIncludeInTracking(event.target.checked)}
                  type="checkbox"
                />
                <span>Include in consolidated tracking</span>
              </label>
              <p className="form-note">The balance is recorded exactly as entered. No bank or provider connection is made.</p>
            </>
          )}
          {formError && <p className="form-error-message" role="alert">{formError}</p>}
          <div className="account-form-actions">
            <Button disabled={saving} onClick={onClose} type="button" variant="secondary">Cancel</Button>
            <Button disabled={saving} type="submit">{saving ? "Saving…" : isNew ? "Add account" : "Save changes"}</Button>
          </div>
        </form>
      </section>
    </div>
  );
}

function accountTypeLabel(type: AccountType): string {
  return accountTypes.find((option) => option.value === type)?.label ?? type;
}

function statusLabel(status: AccountStatus): string {
  switch (status) {
    case "ACTIVE":
      return "Active";
    case "INACTIVE":
      return "Inactive";
    case "ARCHIVED":
      return "Archived";
  }
}

function iconForAccount(type: AccountType): "wallet" | "credit-card" | "cash" | "briefcase" {
  switch (type) {
    case "BANK":
    case "MOBILE_MONEY":
      return "credit-card";
    case "CASH_WALLET":
      return "cash";
    case "SAVINGS":
      return "wallet";
    case "INVESTMENT":
    case "CRYPTOCURRENCY":
      return "briefcase";
  }
}
