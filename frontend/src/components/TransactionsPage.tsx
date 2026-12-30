import { useEffect, useRef, useState } from "react";
import { listAccounts, type FinancialAccount } from "../api/accountApi";
import {
  listCategories,
  listTransactions,
  newIdempotencyKey,
  reverseTransaction,
  type Transaction,
  type TransactionCategory,
  type TransactionHistory,
  type TransactionType,
} from "../api/transactionApi";
import { listImportedStatements, type ImportedStatement } from "../api/statementApi";
import { formatMoney } from "../utils/money";
import { useIsPhone } from "../utils/useIsPhone";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { ImportedStatements } from "./ImportedStatements";
import { Loading } from "./Loading";
import { PhoneTransactionList } from "./PhoneTransactionList";
import { StatementImport } from "./StatementImport";
import { TransactionForm } from "./TransactionForm";
import { TransactionRow, typeLabels } from "./TransactionRow";

const pageSize = 25;

interface PageData {
  accounts: FinancialAccount[];
  categories: TransactionCategory[];
  history: TransactionHistory;
}

function messageFrom(error: unknown): string {
  return error instanceof Error
    ? error.message
    : "FINWATCH could not complete this transaction action. Try again.";
}

interface TransactionsPageProps {
  /** Shows only this account's history to begin with. */
  initialAccountId?: string;
  /** Opens the form at once, for a shortcut on another page. */
  startAdding?: boolean;
  onStarted?: () => void;
  onOpenAccounts: () => void;
}

export function TransactionsPage({ initialAccountId = "", startAdding = false, onStarted, onOpenAccounts }: TransactionsPageProps) {
  const isPhone = useIsPhone();
  const [data, setData] = useState<PageData | null>(null);
  const [loadError, setLoadError] = useState("");
  const [actionError, setActionError] = useState("");
  const [notice, setNotice] = useState("");
  const [accountId, setAccountId] = useState(initialAccountId);
  const [type, setType] = useState<TransactionType | "">("");
  const [page, setPage] = useState(0);
  const [refreshCount, setRefreshCount] = useState(0);
  const [adding, setAdding] = useState(startAdding);
  const [importing, setImporting] = useState(false);
  const [statements, setStatements] = useState<ImportedStatement[]>([]);
  const [deletingStatement, setDeletingStatement] = useState(false);
  const [reversingId, setReversingId] = useState("");
  // Retrying a reversal reuses its key, so an unclear network failure cannot be applied twice.
  const reversalKeys = useRef(new Map<string, string>());

  // The shortcut counts once: coming back later must not open the form again.
  useEffect(() => onStarted?.(), []);

  const refresh = () => setRefreshCount((count) => count + 1);

  useEffect(() => {
    let current = true;
    async function load() {
      setLoadError("");
      try {
        const [accounts, categories, history] = await Promise.all([
          listAccounts(true),
          listCategories(),
          listTransactions({ accountId, type, page, size: pageSize }),
        ]);
        if (current) setData({ accounts, categories, history });
      } catch (error) {
        if (current) setLoadError(messageFrom(error));
      }
    }
    void load();
    return () => {
      current = false;
    };
  }, [accountId, type, page, refreshCount]);

  useEffect(() => {
    let current = true;
    // Only the button to delete one needs these, so the page does not wait for them or fail with them.
    listImportedStatements().then((items) => {
      if (current) setStatements(items);
    }, () => undefined);
    return () => {
      current = false;
    };
  }, [refreshCount]);

  async function reverse(transaction: Transaction) {
    const amount = formatMoney(transaction.amount, transaction.currency);
    if (!window.confirm(
      `Reverse “${transaction.description}” (${amount})? A matching opposite entry is added and the original stays in your history.`,
    )) return;

    const key = reversalKeys.current.get(transaction.id) ?? newIdempotencyKey();
    reversalKeys.current.set(transaction.id, key);
    setReversingId(transaction.id);
    setActionError("");
    setNotice("");
    try {
      await reverseTransaction(transaction.id, key);
      setNotice("Transaction reversed.");
    } catch (error) {
      setActionError(messageFrom(error));
    } finally {
      setReversingId("");
      refresh();
    }
  }

  const activeAccounts = data?.accounts.filter((account) => account.status === "ACTIVE") ?? [];
  const filtered = accountId !== "" || type !== "";

  function openForm() {
    setActionError("");
    setNotice("");
    setAdding(true);
  }

  function openImport() {
    setActionError("");
    setNotice("");
    setImporting(true);
  }

  function chooseType(next: TransactionType | "") {
    setType(next);
    setPage(0);
  }

  const addButton = activeAccounts.length > 0 && (
    <Button aria-label="Add transaction" onClick={openForm}>
      <Icon name="plus" size={17} /> {isPhone ? "Add" : "Add transaction"}
    </Button>
  );
  const importButton = activeAccounts.length > 0 && (
    <Button onClick={openImport} variant="secondary">
      <Icon name="download" size={17} /> Import statement
    </Button>
  );
  const statementsButton = statements.length > 0 && (
    <Button
      onClick={() => {
        setActionError("");
        setNotice("");
        setDeletingStatement(true);
      }}
      variant="secondary"
    >
      <Icon name="x" size={17} /> Delete a statement
    </Button>
  );
  const typeChoices: [TransactionType | "", string][] = [
    ["", "All types"], ...(Object.entries(typeLabels) as [TransactionType, string][]),
  ];

  return (
    <section className="accounts-page transactions-page" aria-label="Transactions">
      {!isPhone && (
        <div className="accounts-toolbar">
          <p className="accounts-description">Saved transactions are never edited. Reverse one to correct it.</p>
          <div className="toolbar-actions">{statementsButton}{importButton}{addButton}</div>
        </div>
      )}

      {actionError && <p className="accounts-message accounts-error" role="alert">{actionError}</p>}
      {notice && <p className="accounts-message accounts-success" role="status">{notice}</p>}
      {loadError && (
        <div className="accounts-load-error" role="alert">
          <p>{loadError}</p>
          <Button onClick={refresh} variant="secondary">Try again</Button>
        </div>
      )}

      {!data ? (
        !loadError && <Loading label="Loading your transactions…" />
      ) : data.accounts.length === 0 ? (
        <EmptyState
          title="Add an account first"
          description="Every transaction belongs to one of your accounts. Add an account, then record your income and expenses here."
          kind="Transactions"
        >
          <Button onClick={onOpenAccounts}>Go to accounts</Button>
        </EmptyState>
      ) : (
        <>
          {activeAccounts.length === 0 && (
            <p className="accounts-message">Activate an account to record new transactions.</p>
          )}
          <div className="transaction-filters">
            <div className="form-field">
              <label className="field-label" htmlFor="filter-account">Account</label>
              <select
                className="select-control"
                id="filter-account"
                onChange={(event) => {
                  setAccountId(event.target.value);
                  setPage(0);
                }}
                value={accountId}
              >
                <option value="">All accounts</option>
                {data.accounts.map((account) => (
                  <option key={account.id} value={account.id}>{account.name}</option>
                ))}
              </select>
            </div>
            {isPhone ? addButton : (
              <div className="form-field">
                <label className="field-label" htmlFor="filter-type">Type</label>
                <select
                  className="select-control"
                  id="filter-type"
                  onChange={(event) => chooseType(event.target.value as TransactionType | "")}
                  value={type}
                >
                  {typeChoices.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
                </select>
              </div>
            )}
          </div>
          {isPhone && (importButton || statementsButton) && (
            <div className="statement-buttons">{importButton}{statementsButton}</div>
          )}
          {isPhone && (
            <div aria-label="Type" className="phone-chips" role="group">
              {typeChoices.map(([value, label]) => (
                <button aria-pressed={type === value} key={value} onClick={() => chooseType(value)} type="button">
                  {label}
                </button>
              ))}
            </div>
          )}

          {data.history.items.length === 0 ? (
            <EmptyState
              title={filtered ? "No matching transactions" : "No transactions yet"}
              description={filtered
                ? "Try another account or type."
                : "Record money you received or spent, and it will appear here."}
              kind="Transactions"
            />
          ) : isPhone ? (
            <PhoneTransactionList
              busy={reversingId !== ""}
              label="Transaction history"
              onReverse={(transaction) => void reverse(transaction)}
              transactions={data.history.items}
            />
          ) : (
            <ul className="transaction-list surface-card" aria-label="Transaction history">
              {data.history.items.map((transaction) => (
                <TransactionRow
                  busy={reversingId !== ""}
                  key={`${transaction.id}:${transaction.accountId}`}
                  onReverse={() => void reverse(transaction)}
                  transaction={transaction}
                />
              ))}
            </ul>
          )}

          {(page > 0 || data.history.totalItems > pageSize) && (
            <nav className="transaction-pages" aria-label="Transaction pages">
              <Button disabled={page === 0} onClick={() => setPage(page - 1)} variant="secondary">Newer</Button>
              <span>Page {page + 1} of {Math.max(1, Math.ceil(data.history.totalItems / pageSize))}</span>
              <Button
                disabled={(page + 1) * pageSize >= data.history.totalItems}
                onClick={() => setPage(page + 1)}
                variant="secondary"
              >
                Older
              </Button>
            </nav>
          )}
        </>
      )}

      {importing && data && activeAccounts.length > 0 && (
        <StatementImport
          accounts={activeAccounts}
          categories={data.categories}
          initialAccountId={accountId}
          onClose={() => setImporting(false)}
          onImported={(result, account) => {
            setImporting(false);
            setPage(0);
            setNotice([
              `${result.imported} transaction${result.imported === 1 ? "" : "s"} saved.`,
              result.skipped > 0 ? `${result.skipped} had been imported before.` : "",
              `${account.name} is now ${formatMoney(result.balance, account.currency)}.`,
            ].filter(Boolean).join(" "));
            refresh();
          }}
        />
      )}

      {deletingStatement && (
        <ImportedStatements
          onClose={() => setDeletingStatement(false)}
          onDeleted={(statement, { removed, balance }) => {
            setDeletingStatement(false);
            setPage(0);
            setNotice(`Statement deleted. ${removed} transaction${removed === 1 ? "" : "s"} removed. `
              + `${statement.accountName} is now ${formatMoney(balance, statement.currency)}.`);
            refresh();
          }}
          statements={statements}
        />
      )}

      {adding && data && activeAccounts.length > 0 && (
        <TransactionForm
          accounts={activeAccounts}
          categories={data.categories}
          initialAccountId={accountId}
          onCategoriesChange={(categories) => setData((current) => current && { ...current, categories })}
          onClose={() => {
            setAdding(false);
            refresh();
          }}
          onSaved={(saved) => {
            setAdding(false);
            setPage(0);
            setNotice(saved.type === "INCOME" ? "Income recorded." : "Expense recorded.");
            refresh();
          }}
        />
      )}
    </section>
  );
}
