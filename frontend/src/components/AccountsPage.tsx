import { useCallback, useEffect, useState, type FormEvent } from "react";
import {
  archiveAccount,
  createAccount,
  listAccounts,
  restoreAccount,
  setAccountStatus,
  setAccountTracking,
  updateAccount,
  type AccountClass,
  type AccountDetailsInput,
  type AccountType,
  type CreateAccountInput,
  type FinancialAccount,
} from "../api/accountApi";
import { ApiError } from "../api/client";
import { accountTypeLabels } from "../utils/accountLabels";
import { formatMoney, validOpeningBalance } from "../utils/money";
import { AccountCard } from "./AccountCard";
import { AccountDetailsCard } from "./AccountDetailsCard";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { TextField } from "./TextField";

function messageFrom(error: unknown): string {
  if (error instanceof ApiError) return error.message;
  if (error instanceof Error) return error.message;
  return "FINWATCH could not complete this account action. Try again.";
}

interface AccountsPageProps {
  defaultCurrency?: string;
  holderName?: string;
  /** Opens this account's details once the accounts have loaded. */
  initialAccountId?: string;
  onOpenTransactions?: (accountId: string) => void;
}

export function AccountsPage({
  defaultCurrency = "",
  holderName = "",
  initialAccountId = "",
  onOpenTransactions = () => undefined,
}: AccountsPageProps) {
  const [accounts, setAccounts] = useState<FinancialAccount[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [actionError, setActionError] = useState("");
  const [notice, setNotice] = useState("");
  const [editing, setEditing] = useState<FinancialAccount | null>(null);
  const [detailsId, setDetailsId] = useState(initialAccountId);
  const [creating, setCreating] = useState(false);
  const [busyAccountId, setBusyAccountId] = useState("");

  const current = accounts.filter((account) => account.status !== "ARCHIVED");
  const removed = accounts.filter((account) => account.status === "ARCHIVED");
  const details = accounts.find((account) => account.id === detailsId);

  const reload = useCallback(async () => {
    setLoading(true);
    setLoadError("");
    try {
      setAccounts(await listAccounts(true));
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

  function confirmRemoval(account: FinancialAccount) {
    if (!window.confirm(
      `Remove “${account.name}”? It leaves your list and your totals. Its balance and history are kept, so you can restore it later.`,
    )) return;
    void changeAccount(account, () => archiveAccount(account.id), "Account removed. You can restore it below.");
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
      ) : current.length === 0 ? (
        <EmptyState
          title="No accounts yet"
          description="Add a bank, mobile money, cash, savings, investment or cryptocurrency account to start organizing your own financial information. No provider connection is required."
          kind="Accounts"
        >
          <Button onClick={() => setCreating(true)}><Icon name="plus" size={17} /> {removed.length === 0 ? "Add your first account" : "Add an account"}</Button>
        </EmptyState>
      ) : (
        <div className="account-grid">
          {current.map((account) => (
            <AccountCard account={account} holderName={holderName} key={account.id}>
              <p className="account-meta">
                <span>{account.accountClass === "ASSET" ? "Asset" : "Liability"} · {account.currency}</span>
                <span className={account.includeInTracking ? "tracking-enabled" : ""}>
                  {account.includeInTracking ? "Included in tracking" : "Excluded from tracking"}
                </span>
              </p>
              <div className="account-actions">
                <Button
                  onClick={() => setDetailsId(account.id)}
                  type="button"
                  variant="primary"
                >
                  Details
                </Button>
                <Button onClick={() => onOpenTransactions(account.id)} type="button" variant="secondary">
                  Transactions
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
                  disabled={busyAccountId === account.id}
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
                  disabled={busyAccountId === account.id}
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
                <Button
                  className="button-remove"
                  disabled={busyAccountId === account.id}
                  onClick={() => confirmRemoval(account)}
                  type="button"
                  variant="quiet"
                >
                  Remove
                </Button>
              </div>
            </AccountCard>
          ))}
        </div>
      )}

      {!loading && !loadError && removed.length > 0 && (
        <section aria-labelledby="removed-accounts-heading" className="removed-accounts surface-card">
          <h3 id="removed-accounts-heading">Removed accounts</h3>
          <p className="accounts-description">Not in your totals. Restore one to use it again.</p>
          <ul>
            {removed.map((account) => (
              <li key={account.id}>
                <span>
                  <strong>{account.name}</strong>
                  <span className="accounts-description">{formatMoney(account.currentBalance, account.currency)}</span>
                </span>
                <Button
                  aria-label={`Restore ${account.name}`}
                  disabled={busyAccountId === account.id}
                  onClick={() => void changeAccount(account, () => restoreAccount(account.id), "Account restored.")}
                  type="button"
                  variant="secondary"
                >
                  Restore
                </Button>
              </li>
            ))}
          </ul>
        </section>
      )}

      {(creating || editing) && (
        <AccountForm
          account={editing}
          defaultCurrency={defaultCurrency}
          onClose={() => {
            setCreating(false);
            setEditing(null);
            setActionError("");
          }}
          onSave={saveAccount}
        />
      )}
      {details && (
        <AccountDetailsCard
          account={details}
          holderName={holderName}
          onClose={() => setDetailsId("")}
          onOpenTransactions={() => onOpenTransactions(details.id)}
        />
      )}
    </section>
  );
}

interface AccountFormProps {
  account: FinancialAccount | null;
  defaultCurrency: string;
  onClose: () => void;
  onSave: (input: CreateAccountInput | AccountDetailsInput) => Promise<void>;
}

function AccountForm({ account, defaultCurrency, onClose, onSave }: AccountFormProps) {
  const [name, setName] = useState(account?.name ?? "");
  const [type, setType] = useState<AccountType>(account?.type ?? "BANK");
  const [accountClass, setAccountClass] = useState<AccountClass>(account?.accountClass ?? "ASSET");
  const [providerName, setProviderName] = useState(account?.providerName ?? "");
  const [accountNumberLast4, setAccountNumberLast4] = useState(account?.accountNumberLast4 ?? "");
  const [currency, setCurrency] = useState(account?.currency ?? defaultCurrency);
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
    if (type !== "CASH_WALLET" && accountNumberLast4 && accountNumberLast4.length !== 4) {
      setFormError("Enter exactly the last 4 digits of the account number, or leave it empty.");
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
      accountNumberLast4: type === "CASH_WALLET" ? "" : accountNumberLast4,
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
              {Object.entries(accountTypeLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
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
          {type !== "CASH_WALLET" && (
            <TextField
              autoComplete="off"
              hint="The end of your account number. Never enter the full number."
              id="account-last4"
              inputMode="numeric"
              label="Last 4 digits (optional)"
              onChange={(event) => setAccountNumberLast4(event.target.value.replace(/\D/g, "").slice(-4))}
              value={accountNumberLast4}
            />
          )}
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
