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
import {
  listConnectableCountries, listConnections, listInstitutions, listReviews, type Approval, type Connection,
} from "../api/connectionApi";
import { getCountryServices, type Institution } from "../api/countryApi";
import { accountTypeLabels } from "../utils/accountLabels";
import { addMoney, formatMoney, validOpeningBalance } from "../utils/money";
import { useIsPhone } from "../utils/useIsPhone";
import { AccountCard, type AccountConnection } from "./AccountCard";
import { AccountDetailsCard } from "./AccountDetailsCard";
import { Button } from "./Button";
import { ConnectDialog } from "./ConnectDialog";
import { ConnectionsPanel } from "./ConnectionsPanel";
import { FormPageClose } from "./FormPageClose";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { Loading } from "./Loading";
import { PhoneWallet } from "./PhoneWallet";
import { ShareChart } from "./ShareChart";
import { TextField } from "./TextField";

function messageFrom(error: unknown): string {
  if (error instanceof ApiError) return error.message;
  if (error instanceof Error) return error.message;
  return "FINWATCH could not complete this account action. Try again.";
}

interface AccountsPageProps {
  countryCode?: string;
  defaultCurrency?: string;
  holderName?: string;
  /** Opens this account's details once the accounts have loaded. */
  initialAccountId?: string;
  onOpenTransactions?: (accountId: string) => void;
  /** What an institution sent back, when the person has just approved there. */
  approval?: Approval | null;
  onApprovalUsed?: () => void;
  /** Opens the payments that wait for a decision. */
  onOpenReview?: () => void;
}

export function AccountsPage({
  countryCode = "",
  defaultCurrency = "",
  holderName = "",
  initialAccountId = "",
  onOpenTransactions = () => undefined,
  approval = null,
  onApprovalUsed = () => undefined,
  onOpenReview = () => undefined,
}: AccountsPageProps) {
  const isPhone = useIsPhone();
  const [accounts, setAccounts] = useState<FinancialAccount[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [actionError, setActionError] = useState("");
  const [notice, setNotice] = useState("");
  const [editing, setEditing] = useState<FinancialAccount | null>(null);
  const [detailsId, setDetailsId] = useState(initialAccountId);
  const [creating, setCreating] = useState(false);
  const [busyAccountId, setBusyAccountId] = useState("");
  const [connections, setConnections] = useState<Connection[]>([]);
  const [comingSoon, setComingSoon] = useState(false);
  const [reviews, setReviews] = useState(0);
  // The institution to approve again, or an empty code to choose one.
  const [connecting, setConnecting] = useState<{ institutionCode: string; countryCode?: string } | null>(null);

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

  // The label goes away by itself once the server reports an institution that works.
  useEffect(() => {
    let current = true;
    Promise.all([listInstitutions(), listConnectableCountries()]).then(
      ([list, countries]) => {
        if (current) {
          setComingSoon(!list.some((item) => item.status === "ACTIVE")
            && !countries.some((country) => country.connectable > 0));
        }
      },
      () => undefined,
    );
    return () => {
      current = false;
    };
  }, []);

  const reloadConnections = useCallback(async () => {
    try {
      const list = await listConnections();
      setConnections(list);
      // The count is only a hint, so the connections do not depend on it.
      setReviews(list.length === 0 ? 0 : await listReviews().then((items) => items.length, () => 0));
    } catch {
      // The accounts are still useful without it, and show no connection they cannot prove.
      setConnections([]);
    }
  }, []);

  useEffect(() => {
    void reload();
    void reloadConnections();
  }, [reload, reloadConnections]);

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
      `Remove “${account.name}”? It leaves your list and your balance. Its past income and expenses still count, and you can restore it later.`,
    )) return;
    void changeAccount(account, () => archiveAccount(account.id), "Account removed. You can restore it below.");
  }

  function startAdding() {
    setActionError("");
    setNotice("");
    setCreating(true);
    setEditing(null);
  }

  const connectionOf = (account: FinancialAccount) => accountConnection(account, connections, holderName);

  const actionsFor = (account: FinancialAccount) => (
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
  );

  return (
    <section className="accounts-page financial-accounts-page" aria-label="Financial accounts">
      <div className="accounts-toolbar">
        <p className="accounts-description">Your accounts are kept separate by currency.</p>
        <div className="accounts-toolbar-actions">
          <Button onClick={() => setConnecting({ institutionCode: "" })} type="button" variant="secondary">
            {isPhone ? "Connect" : "Connect a bank or mobile money"}
            {comingSoon && <span className="connect-status">{isPhone ? "Soon" : "Coming soon"}</span>}
          </Button>
          <Button aria-label="Add account" onClick={startAdding}>
            <Icon name="plus" size={17} /> {isPhone ? "Add" : "Add account"}
          </Button>
        </div>
      </div>

      {actionError && !creating && !editing && <p className="accounts-message accounts-error" role="alert">{actionError}</p>}
      {notice && <p className="accounts-message accounts-success" role="status">{notice}</p>}
      <ConnectionsPanel
        accounts={accounts}
        approval={approval}
        connections={connections}
        onApprovalUsed={onApprovalUsed}
        onChanged={async () => {
          await Promise.all([reload(), reloadConnections()]);
        }}
        onOpenReview={onOpenReview}
        onReconnect={({ institutionCode, countryCode: country }) => setConnecting({ institutionCode, countryCode: country })}
        reviews={reviews}
      />
      {loading ? (
        <Loading label="Loading your accounts…" />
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
      ) : isPhone ? (
        <PhoneWallet accounts={current} connectionOf={connectionOf}>{actionsFor}</PhoneWallet>
      ) : (
        <div className="account-grid">
          {current.map((account) => (
            <AccountCard account={account} connection={connectionOf(account)} holderName={holderName} key={account.id}>
              <p className="account-meta">
                <span>{account.accountClass === "ASSET" ? "Asset" : "Liability"} · {account.currency}</span>
                <span className={account.includeInTracking ? "tracking-enabled" : ""}>
                  {account.includeInTracking ? "Included in tracking" : "Excluded from tracking"}
                </span>
              </p>
              {actionsFor(account)}
            </AccountCard>
          ))}
        </div>
      )}

      {!loading && !loadError && <BalanceShares accounts={current} />}

      {!loading && !loadError && removed.length > 0 && (
        <section aria-labelledby="removed-accounts-heading" className="removed-accounts surface-card">
          <h3 id="removed-accounts-heading">Removed accounts</h3>
          <p className="accounts-description">Not in your balance. Restore one to use it again.</p>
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
          countryCode={countryCode}
          defaultCurrency={defaultCurrency}
          onClose={() => {
            setCreating(false);
            setEditing(null);
            setActionError("");
          }}
          onSave={saveAccount}
        />
      )}
      {connecting !== null && (
        <ConnectDialog
          countryCode={connecting.countryCode ?? countryCode}
          institutionCode={connecting.institutionCode}
          onAddByHand={() => {
            setConnecting(null);
            startAdding();
          }}
          onClose={() => setConnecting(null)}
          onImportStatement={() => onOpenTransactions("")}
        />
      )}
      {details && (
        <AccountDetailsCard
          account={details}
          connection={connectionOf(details)}
          holderName={holderName}
          onClose={() => setDetailsId("")}
          onOpenTransactions={() => onOpenTransactions(details.id)}
        />
      )}
    </section>
  );
}

function accountConnection(
  account: FinancialAccount, connections: Connection[], holderName: string,
): AccountConnection | undefined {
  for (const connection of connections) {
    const linked = connection.accounts.find((item) => item.financialAccountId === account.id && item.chosen);
    if (linked) {
      return {
        status: connection.status !== "ACTIVE" ? "EXPIRED" : connection.lastError ? "SYNC_FAILED" : "CONNECTED",
        holderName,
        lastSyncedAt: connection.lastSyncedAt,
        availableBalance: linked.availableBalance,
        pendingAmount: null,
      };
    }
  }
  return undefined;
}

/** How the money held in each currency is spread. Debts are left out, because they are not held. */
function BalanceShares({ accounts }: { accounts: FinancialAccount[] }) {
  const held = accounts.filter((account) => account.accountClass === "ASSET" && Number(account.currentBalance) > 0);
  const currencies = [...new Set(held.map((account) => account.currency))]
    .map((currency) => ({ currency, parts: held.filter((account) => account.currency === currency) }))
    .filter(({ parts }) => parts.length > 1);
  return currencies.map(({ currency, parts }) => {
    const total = parts.reduce((sum, account) => addMoney(sum, account.currentBalance), "0");
    const title = `Where your ${currency} is`;
    return (
      <section aria-label={title} className="overview-panel surface-card" key={currency}>
        <div className="overview-panel-heading">
          <h2>{title}</h2>
          <strong>{formatMoney(total, currency)}</strong>
        </div>
        <ShareChart
          label={title}
          shares={[...parts]
            .sort((first, second) => Number(second.currentBalance) - Number(first.currentBalance))
            .map((account) => ({
              id: account.id,
              name: account.name,
              value: formatMoney(account.currentBalance, currency),
              note: `${((Number(account.currentBalance) / Number(total)) * 100).toFixed(1)}% of money held`,
              amount: Number(account.currentBalance),
            }))}
        />
      </section>
    );
  });
}

interface AccountFormProps {
  account: FinancialAccount | null;
  countryCode: string;
  defaultCurrency: string;
  onClose: () => void;
  onSave: (input: CreateAccountInput | AccountDetailsInput) => Promise<void>;
}

const typedProvider = "typed";

function AccountForm({ account, countryCode, defaultCurrency, onClose, onSave }: AccountFormProps) {
  const [name, setName] = useState(account?.name ?? "");
  const [type, setType] = useState<AccountType>(account?.type ?? "BANK");
  const [accountClass, setAccountClass] = useState<AccountClass>(account?.accountClass ?? "ASSET");
  const [providerName, setProviderName] = useState(account?.providerName ?? "");
  const [institutions, setInstitutions] = useState<Institution[]>([]);
  const [typing, setTyping] = useState(false);
  const [accountNumberLast4, setAccountNumberLast4] = useState(account?.accountNumberLast4 ?? "");
  const [currency, setCurrency] = useState(account?.currency ?? defaultCurrency);
  const [currentBalance, setCurrentBalance] = useState("");
  const [includeInTracking, setIncludeInTracking] = useState(true);
  const [formError, setFormError] = useState("");
  const [saving, setSaving] = useState(false);
  const isNew = account === null;
  const hasMobileMoney = institutions.length === 0 || institutions.some((item) => item.kind === "MOBILE_MONEY");
  const names = type === "CASH_WALLET" || type === "CRYPTOCURRENCY" ? [] : institutions
    .filter((item) => (item.kind === "MOBILE_MONEY") === (type === "MOBILE_MONEY"))
    .map((item) => item.name);
  const typesProvider = names.length === 0 || typing || (providerName !== "" && !names.includes(providerName));

  useEffect(() => {
    if (!countryCode) return;
    let current = true;
    // Without the list, the name is typed instead.
    getCountryServices(countryCode).then(
      (services) => { if (current) setInstitutions(services.institutions ?? []); },
      () => undefined,
    );
    return () => {
      current = false;
    };
  }, [countryCode]);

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
    const startingBalance = currentBalance.trim() || "0";
    if (isNew && !validOpeningBalance(startingBalance)) {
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
      ? { ...details, currentBalance: startingBalance, includeInTracking }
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
    <div className="account-form-backdrop form-page" onMouseDown={(event) => {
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
          <FormPageClose busy={saving} label="Close account form" onClose={onClose} />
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
            <select className="select-control" id="account-type" onChange={(event) => {
              setType(event.target.value as AccountType);
              setTyping(false);
              if (names.includes(providerName)) setProviderName("");
            }} value={type}>
              {Object.entries(accountTypeLabels)
                .filter(([value]) => value !== "MOBILE_MONEY" || hasMobileMoney || type === "MOBILE_MONEY")
                .map(([value, label]) => <option key={value} value={value}>{label}</option>)}
            </select>
          </div>
          <div className="form-field">
            <label className="field-label" htmlFor="account-class">Classification</label>
            <select className="select-control" id="account-class" onChange={(event) => setAccountClass(event.target.value as AccountClass)} value={accountClass}>
              <option value="ASSET">Asset</option>
              <option value="LIABILITY">Liability</option>
            </select>
          </div>
          <div className="form-field">
            {names.length > 0 && (
              <>
                <label className="field-label" htmlFor="account-institution">
                  {type === "MOBILE_MONEY" ? "Mobile money service (optional)" : "Bank (optional)"}
                </label>
                <select
                  className="select-control"
                  id="account-institution"
                  onChange={(event) => {
                    const chosen = event.target.value;
                    setTyping(chosen === typedProvider);
                    setProviderName(chosen === typedProvider ? "" : chosen);
                  }}
                  value={typesProvider ? typedProvider : providerName}
                >
                  <option value="">Choose from the list</option>
                  {names.map((item) => <option key={item} value={item}>{item}</option>)}
                  <option value={typedProvider}>Not listed, I’ll type it</option>
                </select>
              </>
            )}
            {typesProvider && (
              <TextField
                autoComplete="organization"
                id="account-provider"
                label={names.length > 0 ? "Its name" : "Bank or provider (optional)"}
                maxLength={120}
                onChange={(event) => {
                  setTyping(true);
                  setProviderName(event.target.value);
                }}
                value={providerName}
              />
            )}
          </div>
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
                hint="Leave it empty to start at 0.00. FINWATCH then updates the balance from what you record."
                inputMode="decimal"
                label="Starting balance (optional)"
                onChange={(event) => setCurrentBalance(event.target.value)}
                placeholder="0.00"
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
              <p className="form-note">No bank or provider connection is made.</p>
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
