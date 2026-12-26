import { useEffect, useState, type ReactNode } from "react";
import { listAccounts, type FinancialAccount } from "../api/accountApi";
import {
  getDashboard,
  type CurrencySummary,
  type Dashboard,
  type DateRange,
} from "../api/dashboardApi";
import { listTransactions, type Transaction } from "../api/transactionApi";
import { formatDate, localDate } from "../utils/dates";
import { formatMoney, isZeroMoney } from "../utils/money";
import { customRange, periodLabels, rangeFor, type Period } from "../utils/periods";
import { useIsPhone } from "../utils/useIsPhone";
import { AccountCard } from "./AccountCard";
import { BarList } from "./BarList";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { IncomeExpenseChart } from "./IncomeExpenseChart";
import { PhoneBalance } from "./PhoneBalance";
import { PhoneTransactionList } from "./PhoneTransactionList";
import { TextField } from "./TextField";
import { TransactionRow } from "./TransactionRow";
import { WeekSpending } from "./WeekSpending";
import { Loading } from "./Loading";

const recentCount = 6;
const cardCount = 3;

interface OverviewPageProps {
  holderName?: string;
  onOpenAccount: (accountId: string) => void;
  onAddTransaction: () => void;
  onOpenReports: () => void;
  onOpenTransfers: () => void;
  onOpenAccounts: () => void;
  onOpenTransactions: () => void;
  onOpenSavings: () => void;
}

export function OverviewPage({
  holderName = "",
  onOpenAccount,
  onOpenAccounts,
  onOpenTransactions,
  onAddTransaction,
  onOpenReports,
  onOpenSavings,
  onOpenTransfers,
}: OverviewPageProps) {
  const isPhone = useIsPhone();
  const [period, setPeriod] = useState<Period>("last30");
  const [range, setRange] = useState<DateRange>(() => rangeFor("last30"));
  const [customFrom, setCustomFrom] = useState("");
  const [customTo, setCustomTo] = useState("");
  const [customError, setCustomError] = useState("");
  const [currency, setCurrency] = useState("");
  const [data, setData] = useState<{ dashboard: Dashboard; recent: Transaction[]; accounts: FinancialAccount[] } | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let current = true;
    setLoading(true);
    setLoadError("");
    Promise.all([
      getDashboard(range),
      listTransactions({ ...range, accountId: "", type: "", page: 0, size: recentCount, trackedOnly: true }),
      listAccounts(),
    ])
      .then(([dashboard, history, accounts]) => {
        if (current) setData({ dashboard, recent: history.items, accounts });
      })
      .catch((error: unknown) => {
        if (!current) return;
        // Figures from another period must not stay under the newly chosen one.
        setData(null);
        setLoadError(error instanceof Error ? error.message : "Your overview could not be loaded.");
      })
      .finally(() => {
        if (current) setLoading(false);
      });
    return () => {
      current = false;
    };
  }, [range, attempt]);

  function choosePeriod(next: Period) {
    setPeriod(next);
    setCustomError("");
    if (next === "custom") {
      setCustomFrom(range.from);
      setCustomTo(range.to ?? localDate());
    } else {
      setRange(rangeFor(next));
    }
  }

  function applyCustomDates() {
    const next = customRange(customFrom, customTo);
    setCustomError(typeof next === "string" ? next : "");
    if (typeof next !== "string") setRange(next);
  }

  const dashboard = data?.dashboard;
  if (dashboard && dashboard.totalAccounts === 0 && dashboard.currencies.length === 0) {
    return (
      <EmptyState
        title="Start with your first account"
        description="Add a bank, mobile money or cash account. Your balances, spending and savings will then appear here."
        kind="Overview"
      >
        <Button onClick={onOpenAccounts}>Add an account</Button>
      </EmptyState>
    );
  }

  const summary = dashboard?.currencies.find((item) => item.currency === currency) ?? dashboard?.currencies[0];
  const cards = data?.accounts.filter((account) =>
    account.includeInTracking && account.currency === summary?.currency) ?? [];

  const accountsPanel = cards.length > 0 && (
      <Panel
        action={<Button onClick={onOpenAccounts} variant="secondary">View all accounts</Button>}
        title="Your accounts"
      >
        {dashboard?.to && dashboard.to !== localDate() && (
          <p className="overview-empty">These cards show today’s balances, not the period above.</p>
        )}
        <div className="account-grid">
          {cards.slice(0, cardCount).map((account) => (
            <AccountCard account={account} holderName={holderName} key={account.id}>
              <div className="account-actions">
                <Button
                  aria-label={`Details of ${account.name}`}
                  onClick={() => onOpenAccount(account.id)}
                  type="button"
                  variant="secondary"
                >
                  Details
                </Button>
              </div>
            </AccountCard>
          ))}
        </div>
      </Panel>
    );
  const recentPanel = (
    <Panel
      action={<Button onClick={onOpenTransactions} variant="secondary">View all transactions</Button>}
      title="Recent activity"
    >
      {!data?.recent.length ? (
        <p className="overview-empty">No transactions in this period.</p>
      ) : isPhone ? (
        <PhoneTransactionList label="Recent transactions" transactions={data.recent} />
      ) : (
        <ul className="overview-recent" aria-label="Recent transactions">
          {data.recent.map((transaction) => (
            <TransactionRow key={`${transaction.id}:${transaction.accountId}`} transaction={transaction} />
          ))}
        </ul>
      )}
    </Panel>
  );

  return (
    <section className="accounts-page overview-page" aria-label="Financial overview">
      <div className="overview-filters">
        <div className="form-field">
          <label className="field-label" htmlFor="overview-period">Period</label>
          <select
            className="select-control"
            id="overview-period"
            onChange={(event) => choosePeriod(event.target.value as Period)}
            value={period}
          >
            {Object.entries(periodLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </div>
        {dashboard && summary && dashboard.currencies.length > 1 && (
          <div className="form-field">
            <label className="field-label" htmlFor="overview-currency">Currency</label>
            <select
              className="select-control"
              id="overview-currency"
              onChange={(event) => setCurrency(event.target.value)}
              value={summary.currency}
            >
              {dashboard.currencies.map((item) => <option key={item.currency}>{item.currency}</option>)}
            </select>
          </div>
        )}
        {period === "custom" && (
          <form
            className="overview-custom"
            noValidate
            onSubmit={(event) => {
              event.preventDefault();
              applyCustomDates();
            }}
          >
            <TextField
              id="overview-from"
              label="From"
              max={localDate()}
              onChange={(event) => setCustomFrom(event.target.value)}
              type="date"
              value={customFrom}
            />
            <TextField
              id="overview-to"
              label="To"
              max={localDate()}
              onChange={(event) => setCustomTo(event.target.value)}
              type="date"
              value={customTo}
            />
            <Button type="submit" variant="secondary">Apply</Button>
          </form>
        )}
      </div>
      {customError && <p className="accounts-message accounts-error" role="alert">{customError}</p>}

      {loadError && (
        <div className="accounts-load-error" role="alert">
          <p>{loadError}</p>
          <Button onClick={() => setAttempt(attempt + 1)} variant="secondary">Try again</Button>
        </div>
      )}
      {!data && !loadError && <Loading label="Loading your overview…" />}

      {data && dashboard && (
        <div className={`overview-content${loading ? " overview-updating" : ""}`} aria-busy={loading}>
          <p className="accounts-description" role="status">
            {formatDate(dashboard.from)}{dashboard.from === localDate() ? "" : ` to ${dashboard.to ? formatDate(dashboard.to) : "today"}`}
            {dashboard.currencies.length > 1 && ". Each currency is shown on its own and never added to another."}
          </p>
          {summary ? (
            <OverviewFigures
              accountsPanel={accountsPanel}
              dashboard={dashboard}
              onAddTransaction={onAddTransaction}
              onOpenReports={onOpenReports}
              onOpenSavings={onOpenSavings}
              onOpenTransfers={onOpenTransfers}
              recentPanel={recentPanel}
              summary={summary}
            />
          ) : (
            <>
              <EmptyState
                title="No tracked accounts"
                description="All your accounts are excluded from tracking. Include one to see its figures here."
                kind="Overview"
              >
                <Button onClick={onOpenAccounts}>Go to accounts</Button>
              </EmptyState>
              {recentPanel}
            </>
          )}
        </div>
      )}
    </section>
  );
}

function OverviewFigures({
  accountsPanel, dashboard, recentPanel, summary, onAddTransaction, onOpenReports, onOpenSavings, onOpenTransfers,
}: {
  accountsPanel: ReactNode;
  dashboard: Dashboard;
  recentPanel: ReactNode;
  onAddTransaction: () => void;
  onOpenReports: () => void;
  onOpenTransfers: () => void;
  summary: CurrencySummary;
  onOpenSavings: () => void;
}) {
  const isPhone = useIsPhone();
  const money = (amount: string) => formatMoney(amount, summary.currency);
  const asOf = dashboard.to ? `On ${formatDate(dashboard.to)}` : "Now";
  const goals = dashboard.goals.filter((goal) => goal.currency === summary.currency);
  const largestExpense = Number(summary.spending[0]?.amount ?? 0);
  const largestBalance = Math.max(0, ...summary.accounts.map((account) => Math.abs(Number(account.balance))));
  const hasFlows = !isZeroMoney(summary.income) || !isZeroMoney(summary.expenses);
  const excluded = dashboard.excludedAccounts;

  const chart = (
    <Panel title="Income and expenses">
      {hasFlows
        ? <IncomeExpenseChart key={`${dashboard.from}:${dashboard.to}:${summary.currency}`} summary={summary} />
        : <p className="overview-empty">No income or expenses in this period.</p>}
    </Panel>
  );
  const week = <WeekSpending currency={summary.currency} key={summary.currency} onOpenReports={onOpenReports} />;
  const breakdowns = (
    <>
      <Panel title="Spending by category">
        {summary.spending.length === 0 ? (
          <p className="overview-empty">No expenses in this period.</p>
        ) : (
          <BarList
            items={summary.spending.map((item) => ({
              id: item.categoryId ?? "none",
              name: item.categoryName ?? "No category",
              value: money(item.amount),
              note: `${item.percent}% of expenses`,
              length: (Number(item.amount) / largestExpense) * 100,
            }))}
            label="Spending by category"
          />
        )}
      </Panel>
      <Panel title="Balance by account">
        {summary.accounts.length === 0 ? (
          <p className="overview-empty">You had no {summary.currency} accounts in this period.</p>
        ) : (
          <BarList
            items={summary.accounts.map((account) => ({
              id: account.id,
              name: account.name,
              value: money(account.balance),
              note: account.percent !== null
                ? `${account.percent}% of money held`
                : isZeroMoney(account.balance) ? "Empty" : "Owed or overdrawn",
              length: largestBalance === 0 ? 0 : (Math.abs(Number(account.balance)) / largestBalance) * 100,
              negative: account.balance.startsWith("-"),
            }))}
            label="Balance by account"
          />
        )}
      </Panel>
      <Panel
        action={<Button onClick={onOpenSavings} variant="secondary">View savings</Button>}
        title="Savings goals"
      >
        {goals.length === 0 ? (
          <p className="overview-empty">No open {summary.currency} goals in this period.</p>
        ) : (
          <BarList
            items={goals.map((goal) => ({
              id: goal.id,
              name: goal.name,
              value: `${goal.percentComplete}%`,
              note: `${money(goal.savedAmount)} of ${money(goal.targetAmount)}${goal.status === "PAUSED" ? " · Paused" : ""}`,
              length: Number(goal.percentComplete),
            }))}
            label="Savings goals progress"
          />
        )}
      </Panel>
    </>
  );
  const smallStats = (
    <>
      <Stat label="Net cash flow" note="Income less expenses" value={money(summary.netCashFlow)} />
      <Stat label="Saved in goals" note={asOf} value={money(summary.saved)} />
      <Stat
        label="Active accounts"
        note={excluded > 0 ? `${excluded} excluded from tracking` : "Now, in all currencies"}
        value={String(dashboard.activeAccounts)}
      />
      <Stat label="Active goals" note="Now, in all currencies" value={String(dashboard.activeGoals)} />
    </>
  );

  if (isPhone) {
    return (
      <>
        <PhoneBalance
          note={asOf}
          onAdd={onAddTransaction}
          onReports={onOpenReports}
          onSave={onOpenSavings}
          onTransfer={onOpenTransfers}
          summary={summary}
        />
        {accountsPanel}
        {week}
        {recentPanel}
        <div className="overview-columns">{breakdowns}</div>
        {chart}
        <dl className="overview-stats">{smallStats}</dl>
      </>
    );
  }

  return (
    <>
      <dl className="overview-stats">
        {summary.accounts.length > 0
          ? <Stat label="Total balance" note={asOf} value={money(summary.balance)} />
          : <Stat label="Total balance" note={`No ${summary.currency} accounts tracked by then`} value="—" />}
        <Stat label="Income" note="In this period" value={money(summary.income)} />
        <Stat label="Expenses" note="In this period" value={money(summary.expenses)} />
        {smallStats}
      </dl>

      <div className="overview-lead">
        {chart}
        {week}
      </div>

      <div className="overview-columns">{breakdowns}</div>
      {accountsPanel}
      {recentPanel}
    </>
  );
}

function Stat({ label, value, note }: { label: string; value: string; note: string }) {
  return (
    <div className="surface-card">
      <dt>{label}</dt>
      <dd>{value}</dd>
      <dd className="overview-stat-note">{note}</dd>
    </div>
  );
}

function Panel({ title, action, children }: { title: string; action?: ReactNode; children: ReactNode }) {
  return (
    <section className="overview-panel surface-card" aria-label={title}>
      <div className="overview-panel-heading">
        <h2>{title}</h2>
        {action}
      </div>
      {children}
    </section>
  );
}
