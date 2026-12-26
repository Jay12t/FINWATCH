import { useEffect, useState, type ReactNode } from "react";
import { listAccounts, type FinancialAccount } from "../api/accountApi";
import {
  getDashboard,
  type CurrencySummary,
  type Dashboard,
} from "../api/dashboardApi";
import { listTransactions, type Transaction } from "../api/transactionApi";
import { localDate } from "../utils/dates";
import { formatMoney, isZeroMoney } from "../utils/money";
import { findOpportunities } from "../utils/opportunities";
import { chartPeriods } from "../utils/periods";
import { useIsPhone } from "../utils/useIsPhone";
import { AccountCard } from "./AccountCard";
import { BalanceChart } from "./BalanceChart";
import { BarList } from "./BarList";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { IncomeExpenseChart } from "./IncomeExpenseChart";
import { PhoneBalance } from "./PhoneBalance";
import { PhoneTransactionList } from "./PhoneTransactionList";
import { TransactionRow } from "./TransactionRow";
import { WeekSpending } from "./WeekSpending";
import { Loading } from "./Loading";
import { NewsList } from "./NewsList";
import { ShareChart } from "./ShareChart";

const recentCount = 6;
const cardCount = 3;

interface OverviewPageProps {
  /** Shown first when there are accounts in several currencies. */
  defaultCurrency?: string;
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
  defaultCurrency = "",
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
  const [days, setDays] = useState<number>(30);
  const [currency, setCurrency] = useState("");
  const [data, setData] = useState<{ dashboard: Dashboard; recent: Transaction[]; accounts: FinancialAccount[] } | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let current = true;
    setLoading(true);
    setLoadError("");
    const range = { from: localDate(1 - days) };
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
  }, [days, attempt]);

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

  const summary = dashboard?.currencies.find((item) => item.currency === currency)
    ?? dashboard?.currencies.find((item) => item.currency === defaultCurrency)
    ?? dashboard?.currencies[0];
  const cards = data?.accounts.filter((account) =>
    account.includeInTracking && account.currency === summary?.currency) ?? [];

  const accountsPanel = cards.length > 0 && (
      <Panel
        action={<Button onClick={onOpenAccounts} variant="secondary">View all accounts</Button>}
        title="Your accounts"
      >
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
      {loadError && (
        <div className="accounts-load-error" role="alert">
          <p>{loadError}</p>
          <Button onClick={() => setAttempt(attempt + 1)} variant="secondary">Try again</Button>
        </div>
      )}
      {!data && !loadError && <Loading label="Loading your overview…" />}

      {data && dashboard && (
        <div className={`overview-content${loading ? " overview-updating" : ""}`} aria-busy={loading}>
          <Panel
            action={dashboard.currencies.length > 1 && summary && (
              <select
                aria-label="Currency"
                className="select-control"
                onChange={(event) => setCurrency(event.target.value)}
                value={summary.currency}
              >
                {dashboard.currencies.map((item) => <option key={item.currency}>{item.currency}</option>)}
              </select>
            )}
            title="How your money is moving"
          >
            {summary && <BalanceChart key={`${dashboard.from}:${summary.currency}`} summary={summary} />}
            <div aria-label="Period" className="chart-periods" role="group">
              {chartPeriods.map((item) => (
                <button
                  aria-label={item.name}
                  aria-pressed={days === item.days}
                  key={item.days}
                  onClick={() => setDays(item.days)}
                  type="button"
                >
                  {item.label}
                </button>
              ))}
            </div>
            {dashboard.currencies.length > 1 && (
              <p className="overview-empty">Each currency is shown on its own and never added to another.</p>
            )}
          </Panel>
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
  const goals = dashboard.goals.filter((goal) => goal.currency === summary.currency);
  const opportunities = findOpportunities(summary, goals);
  const hasFlows = !isZeroMoney(summary.income) || !isZeroMoney(summary.expenses);
  const excluded = dashboard.excludedAccounts;

  const chart = (
    <Panel title="Income and expenses">
      {hasFlows
        ? <IncomeExpenseChart key={`${dashboard.from}:${summary.currency}`} summary={summary} />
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
          <ShareChart
            shares={summary.spending.map((item) => ({
              id: item.categoryId ?? "none",
              name: item.categoryName ?? "No category",
              value: money(item.amount),
              note: `${item.percent}% of expenses`,
              amount: Number(item.amount),
            }))}
            label="Spending by category"
          />
        )}
      </Panel>
      <Panel title="Balance by account">
        {summary.accounts.length === 0 ? (
          <p className="overview-empty">You had no {summary.currency} accounts in this period.</p>
        ) : (
          <ShareChart
            shares={summary.accounts.map((account) => ({
              id: account.id,
              name: account.name,
              value: money(account.balance),
              note: account.percent !== null
                ? `${account.percent}% of money held`
                : isZeroMoney(account.balance) ? "Empty" : "Owed or overdrawn",
              amount: Number(account.balance),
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
  const possibilities = opportunities.length > 0 && (
    <Panel
      action={<Button onClick={onOpenSavings} variant="secondary">{goals.length > 0 ? "Add to savings" : "Start a goal"}</Button>}
      title="What your money could do"
    >
      <ul aria-label="What your money could do" className="opportunity-list">
        {opportunities.map((item) => (
          <li key={item.id}>
            <span aria-hidden="true" className="opportunity-icon"><Icon name={item.icon} size={18} /></span>
            <strong>{item.title}</strong>
            <p>{item.detail}</p>
          </li>
        ))}
      </ul>
      <p className="overview-empty">Worked out from your own records. Not financial advice.</p>
    </Panel>
  );
  const news = <Panel title="Financial news"><NewsList /></Panel>;
  const smallStats = (
    <>
      <Stat label="Net cash flow" note="Income less expenses" value={money(summary.netCashFlow)} />
      <Stat label="Saved in goals" note="Now" value={money(summary.saved)} />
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
          note="Now"
          onAdd={onAddTransaction}
          onReports={onOpenReports}
          onSave={onOpenSavings}
          onTransfer={onOpenTransfers}
          summary={summary}
        />
        {possibilities}
        {accountsPanel}
        <div className="overview-columns">{breakdowns}</div>
        {week}
        {recentPanel}
        {news}
        {chart}
        <dl className="overview-stats">{smallStats}</dl>
      </>
    );
  }

  return (
    <>
      <dl className="overview-stats">
        {summary.accounts.length > 0
          ? <Stat label="Total balance" note="Now" value={money(summary.balance)} />
          : <Stat label="Total balance" note={`No ${summary.currency} accounts tracked`} value="—" />}
        <Stat label="Income" note="In this period" value={money(summary.income)} />
        <Stat label="Expenses" note="In this period" value={money(summary.expenses)} />
        {smallStats}
      </dl>

      <div className="overview-lead">
        {chart}
        {week}
      </div>

      {possibilities}
      <div className="overview-columns">{breakdowns}</div>
      {accountsPanel}
      {recentPanel}
      {news}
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
