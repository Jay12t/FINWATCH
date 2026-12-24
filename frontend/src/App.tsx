import { useLayoutEffect, useMemo, useState, type FormEvent, type ReactNode } from "react";
import { BalanceChart } from "./components/BalanceChart";
import { Icon } from "./components/Icon";
import { Sidebar, type DashboardSection } from "./components/Sidebar";
import { TransactionsPanel, type TransactionFilter } from "./components/TransactionsPanel";
import {
  activityLevels,
  chartData,
  demoTransactions,
  type DateRange,
  type Transaction,
  type TransactionKind,
} from "./data/demoData";
import "./styles.css";

type ThemePreference = "dark" | "light" | "system";

const themeStorageKey = "finwatch.theme";

function getStoredTheme(): ThemePreference {
  const storedTheme = window.localStorage.getItem(themeStorageKey);
  return storedTheme === "dark" || storedTheme === "light" ? storedTheme : "system";
}

type SummaryCardProps = {
  title: string;
  amount: string;
  change: string;
  changeLabel: string;
  icon: "wallet" | "arrow-down" | "arrow-up" | "cash";
  tone: "lime" | "blue" | "orange" | "purple";
  footnote?: ReactNode;
};

function SummaryCard({ title, amount, change, changeLabel, icon, tone, footnote }: SummaryCardProps) {
  return (
    <article className={`summary-card summary-${tone}`}>
      <div className="summary-topline">
        <span className="summary-icon"><Icon name={icon} size={19} /></span>
        <span className="summary-change"><Icon name="trending" size={13} /> {change}</span>
      </div>
      <p className="summary-label">{title}</p>
      <p className="summary-amount">{amount}</p>
      <p className="summary-footnote">{footnote ?? <><span className="summary-period">{changeLabel}</span> vs last month</>}</p>
    </article>
  );
}

interface ActivityOverviewProps {
  onRangeChange: (range: DateRange) => void;
  range: DateRange;
}

function ActivityOverview({ range, onRangeChange }: ActivityOverviewProps) {
  return (
    <section className="panel activity-panel" id="activity" aria-labelledby="activity-title">
      <div className="panel-heading">
        <div>
          <p className="section-kicker">SMALL STEPS, BIG PICTURE</p>
          <h2 id="activity-title">Activity overview</h2>
        </div>
        <label className="select-wrap compact-select">
          <span className="sr-only">Activity date range</span>
          <select value={range} onChange={(event) => onRangeChange(event.target.value as DateRange)}>
            <option>7 days</option>
            <option>30 days</option>
            <option>90 days</option>
          </select>
          <Icon name="chevron-down" size={14} />
        </label>
      </div>
      <div className="activity-stats">
        <div>
          <span className="activity-stat-value">28</span>
          <span className="activity-stat-label">transactions</span>
        </div>
        <div>
          <span className="activity-stat-value">GH₵ 642</span>
          <span className="activity-stat-label">daily average</span>
        </div>
      </div>
      <div className="activity-heatmap" role="img" aria-label="Sample financial activity over the past eight weeks">
        {activityLevels.map((level, index) => (
          <span
            key={`${index}-${level}`}
            className={`heat-cell heat-level-${level}`}
            title={`${level === 0 ? "No" : level} sample activity on day ${index + 1}`}
          />
        ))}
      </div>
      <div className="heatmap-labels"><span>8 weeks ago</span><span>This week</span></div>
      <div className="heatmap-legend" aria-label="Less to more activity">
        <span>Less</span>
        {[0, 1, 2, 3].map((level) => <span key={level} className={`heat-cell heat-level-${level}`} />)}
        <span>More</span>
      </div>
      <div className="activity-insight">
        <span className="insight-icon"><Icon name="sparkles" size={16} /></span>
        <p><strong>Nice rhythm.</strong> You logged activity on 5 of the last 7 days.</p>
      </div>
    </section>
  );
}

function NotificationMenu({
  onClose,
}: {
  onClose: () => void;
}) {
  const [unread, setUnread] = useState(true);

  return (
    <div className="popover notification-popover" role="dialog" aria-label="Notifications">
      <div className="popover-heading">
        <div>
          <strong>Notifications</strong>
          <span>{unread ? "1 new update" : "You're all caught up"}</span>
        </div>
        <button className="icon-button" aria-label="Close notifications" onClick={onClose}>
          <Icon name="x" size={17} />
        </button>
      </div>
      <div className={`notification-item${unread ? " notification-unread" : ""}`}>
        <span className="notification-icon"><Icon name="sparkles" size={17} /></span>
        <div>
          <strong>Your weekly snapshot is ready</strong>
          <p>A fresh look at your sample activity is waiting.</p>
          <span>Just now · Sample update</span>
        </div>
      </div>
      <div className="notification-item">
        <span className="notification-icon notification-muted"><Icon name="shield" size={17} /></span>
        <div>
          <strong>Your privacy comes first</strong>
          <p>This dashboard uses sample data only.</p>
          <span>Today · Privacy</span>
        </div>
      </div>
      <button className="popover-footer" onClick={() => setUnread(false)}>
        Mark all as read
      </button>
    </div>
  );
}

function ProfileMenu({
  onClose,
  theme,
  onThemeChange,
}: {
  onClose: () => void;
  theme: ThemePreference;
  onThemeChange: (theme: ThemePreference) => void;
}) {
  return (
    <div className="popover profile-popover" role="dialog" aria-label="Profile and appearance settings">
      <div className="profile-menu-heading">
        <span className="profile-avatar">AM</span>
        <span><strong>Akosua Mensah</strong><small>Personal space · Demo</small></span>
      </div>
      <div className="profile-theme">
        <span className="profile-theme-label" id="appearance-label">Appearance</span>
        <div className="theme-options" role="group" aria-labelledby="appearance-label">
          {(["dark", "light", "system"] as const).map((option) => (
            <button
              key={option}
              type="button"
              aria-label={option === "system" ? "System Default" : `${option === "dark" ? "Dark" : "Light"} Mode`}
              aria-pressed={theme === option}
              title={option === "system" ? "Use system default" : `Use ${option} mode`}
              onClick={() => onThemeChange(option)}
            >
              {option === "system" ? "System" : option === "dark" ? "Dark" : "Light"}
            </button>
          ))}
        </div>
      </div>
      <button onClick={onClose}><Icon name="settings" size={16} /> Preferences</button>
      <button onClick={onClose}><Icon name="help" size={16} /> Help & support</button>
      <div className="profile-menu-note">Demo profile · No account connected</div>
    </div>
  );
}

interface RecordTransactionModalProps {
  onClose: () => void;
  onSubmit: (transaction: Omit<Transaction, "id">) => void;
}

function RecordTransactionModal({ onClose, onSubmit }: RecordTransactionModalProps) {
  const [kind, setKind] = useState<TransactionKind>("expense");
  const [name, setName] = useState("");
  const [amount, setAmount] = useState("");
  const [category, setCategory] = useState("Shopping");
  const [error, setError] = useState("");

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const parsedAmount = Number(amount);
    if (!name.trim()) {
      setError("Enter a description for this sample transaction.");
      return;
    }
    if (!Number.isFinite(parsedAmount) || parsedAmount <= 0) {
      setError("Enter an amount greater than zero.");
      return;
    }
    onSubmit({
      name: name.trim(),
      detail: "Added in this browser · Sample only",
      category,
      date: "Just now",
      amount: parsedAmount,
      kind,
      initials: name.trim().slice(0, 2).toUpperCase(),
      tone: kind === "income" ? "mint" : "purple",
    });
  }

  return (
    <div className="modal-backdrop" onMouseDown={(event) => {
      if (event.target === event.currentTarget) onClose();
    }}>
      <section
        className="record-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="record-title"
        onKeyDown={(event) => {
          if (event.key === "Escape") onClose();
        }}
      >
        <div className="modal-heading">
          <div>
            <p className="section-kicker">A LITTLE ADMIN, DONE</p>
            <h2 id="record-title">Record a transaction</h2>
          </div>
          <button className="icon-button" aria-label="Close dialog" onClick={onClose}>
            <Icon name="x" />
          </button>
        </div>
        <p className="modal-description">This only updates the sample dashboard in this browser. Nothing is sent to an account.</p>
        <form onSubmit={submit} noValidate>
          <fieldset className="type-toggle">
            <legend>Transaction type</legend>
            <button type="button" className={kind === "expense" ? "type-selected" : ""} onClick={() => setKind("expense")}>
              <Icon name="arrow-up" size={16} /> Expense
            </button>
            <button type="button" className={kind === "income" ? "type-selected type-income" : ""} onClick={() => setKind("income")}>
              <Icon name="arrow-down" size={16} /> Income
            </button>
          </fieldset>
          <label className="form-field">
            <span>Description</span>
            <input autoFocus value={name} onChange={(event) => setName(event.target.value)} placeholder="e.g. Lunch with friends" />
          </label>
          <div className="form-row">
            <label className="form-field">
              <span>Amount (GH₵)</span>
              <input inputMode="decimal" value={amount} onChange={(event) => setAmount(event.target.value)} placeholder="0.00" />
            </label>
            <label className="form-field">
              <span>Category</span>
              <select value={category} onChange={(event) => setCategory(event.target.value)}>
                <option>Shopping</option>
                <option>Groceries</option>
                <option>Transport</option>
                <option>Income</option>
                <option>Transfer</option>
                <option>Other</option>
              </select>
            </label>
          </div>
          {error && <p className="form-error" role="alert">{error}</p>}
          <div className="modal-actions">
            <button type="button" className="secondary-button" onClick={onClose}>Cancel</button>
            <button type="submit" className="primary-button"><Icon name="plus" size={17} /> Add to sample</button>
          </div>
        </form>
      </section>
    </div>
  );
}

export function App() {
  const [theme, setTheme] = useState<ThemePreference>(getStoredTheme);
  const [dateRange, setDateRange] = useState<DateRange>("30 days");
  const [transactionFilter, setTransactionFilter] = useState<TransactionFilter>("all");
  const [transactions, setTransactions] = useState(demoTransactions);
  const [section, setSection] = useState<DashboardSection>("Overview");
  const [collapsed, setCollapsed] = useState(false);
  const [mobileSidebarOpen, setMobileSidebarOpen] = useState(false);
  const [notificationsOpen, setNotificationsOpen] = useState(false);
  const [profileOpen, setProfileOpen] = useState(false);
  const [recordOpen, setRecordOpen] = useState(false);
  const [showBalances, setShowBalances] = useState(true);
  const [searchOpen, setSearchOpen] = useState(false);
  const [search, setSearch] = useState("");
  const [notice, setNotice] = useState("");

  useLayoutEffect(() => {
    window.localStorage.setItem(themeStorageKey, theme);

    const systemTheme = window.matchMedia("(prefers-color-scheme: dark)");
    const applyTheme = () => {
      const useDarkTheme = theme === "dark" || (theme === "system" && systemTheme.matches);
      document.documentElement.dataset.theme = useDarkTheme ? "dark" : "light";
    };

    applyTheme();
    if (theme !== "system") return;

    systemTheme.addEventListener("change", applyTheme);
    return () => systemTheme.removeEventListener("change", applyTheme);
  }, [theme]);

  const visibleTransactions = useMemo(() => transactions.filter((transaction) => {
    const matchesKind = transactionFilter === "all" || transaction.kind === transactionFilter;
    const term = search.trim().toLowerCase();
    const matchesSearch = !term || `${transaction.name} ${transaction.category} ${transaction.detail}`.toLowerCase().includes(term);
    return matchesKind && matchesSearch;
  }), [search, transactionFilter, transactions]);

  function navigate(nextSection: DashboardSection) {
    setSection(nextSection);
    if (nextSection === "Transactions") {
      setTransactionFilter("all");
      document.getElementById("transactions")?.scrollIntoView({ behavior: "smooth", block: "start" });
    } else if (nextSection === "Insights") {
      document.getElementById("insights")?.scrollIntoView({ behavior: "smooth", block: "start" });
    } else {
      document.getElementById("overview")?.scrollIntoView({ behavior: "smooth", block: "start" });
    }
  }

  function addSampleTransaction(transaction: Omit<Transaction, "id">) {
    setTransactions((current) => [{ ...transaction, id: `sample-${Date.now()}` }, ...current]);
    setTransactionFilter("all");
    setSearch("");
    setRecordOpen(false);
    setNotice("Added to this browser’s sample activity only.");
    window.setTimeout(() => setNotice(""), 3800);
    window.setTimeout(() => document.getElementById("transactions")?.scrollIntoView({ behavior: "smooth" }), 80);
  }

  const selectedChart = chartData[dateRange];
  const currentIncome = selectedChart.income[selectedChart.income.length - 1] * 100;
  const currentExpenses = selectedChart.expenses[selectedChart.expenses.length - 1] * 100;

  return (
    <div className={`app-shell${collapsed ? " shell-collapsed" : ""}`}>
      <Sidebar
        activeSection={section}
        collapsed={collapsed}
        mobileOpen={mobileSidebarOpen}
        onNavigate={navigate}
        onToggle={() => setCollapsed((value) => !value)}
        onCloseMobile={() => setMobileSidebarOpen(false)}
      />

      <main className="main-content" id="overview">
        <header className="topbar">
          <button
            className="icon-button mobile-menu-button"
            aria-label="Open navigation"
            aria-expanded={mobileSidebarOpen}
            onClick={() => setMobileSidebarOpen(true)}
          >
            <Icon name="menu" />
          </button>
          <div className="breadcrumbs">
            <span>Workspace</span><Icon name="chevron-right" size={13} /><strong>{section}</strong>
          </div>
          <div className="topbar-actions">
            {searchOpen && (
              <label className="global-search">
                <Icon name="search" size={16} />
                <input autoFocus aria-label="Search transactions" placeholder="Search activity…" value={search} onChange={(event) => setSearch(event.target.value)} />
                <button className="icon-button" aria-label="Close search" onClick={() => { setSearchOpen(false); setSearch(""); }}>
                  <Icon name="x" size={15} />
                </button>
              </label>
            )}
            {!searchOpen && (
              <button className="icon-button topbar-icon" aria-label="Search transactions" onClick={() => setSearchOpen(true)}>
                <Icon name="search" size={18} />
              </button>
            )}
            <div className="popover-anchor">
              <button
                className={`icon-button topbar-icon notification-trigger${notificationsOpen ? " control-active" : ""}`}
                aria-label="Notifications"
                aria-expanded={notificationsOpen}
                onClick={() => { setNotificationsOpen((value) => !value); setProfileOpen(false); }}
              >
                <Icon name="bell" size={18} /><span className="notification-dot" />
              </button>
              {notificationsOpen && <NotificationMenu onClose={() => setNotificationsOpen(false)} />}
            </div>
            <span className="topbar-divider" />
            <div className="popover-anchor">
              <button
                className="profile-trigger"
                aria-label="Open profile menu"
                aria-expanded={profileOpen}
                onClick={() => { setProfileOpen((value) => !value); setNotificationsOpen(false); }}
              >
                <span className="profile-avatar">AM</span>
                <span className="profile-name">Akosua Mensah</span>
                <Icon name="chevron-down" size={15} />
              </button>
              {profileOpen && (
                <ProfileMenu
                  onClose={() => setProfileOpen(false)}
                  theme={theme}
                  onThemeChange={setTheme}
                />
              )}
            </div>
          </div>
        </header>

        <div className="page-content">
          <div className="page-heading">
            <div>
              <div className="greeting-line"><span className="greeting-dot" /> YOUR MONEY, IN FOCUS</div>
              <h1>Good afternoon, Akosua <span aria-hidden="true">✳</span></h1>
              <p>A clearer view of where you are, and where you’re going.</p>
            </div>
            <div className="page-actions">
              <label className="select-wrap date-select">
                <Icon name="calendar" size={16} />
                <span className="sr-only">Choose dashboard date range</span>
                <select value={dateRange} onChange={(event) => setDateRange(event.target.value as DateRange)}>
                  <option>7 days</option>
                  <option>30 days</option>
                  <option>90 days</option>
                </select>
                <Icon name="chevron-down" size={14} />
              </label>
              <button className="primary-button record-button" onClick={() => setRecordOpen(true)}>
                <Icon name="plus" size={17} /><span>Record transaction</span>
              </button>
            </div>
          </div>

          <div className="demo-banner" role="note">
            <span className="demo-pulse" />
            <span><strong>Preview mode</strong> · These are illustrative sample figures, not your actual finances.</span>
            <button className="demo-banner-link" onClick={() => setNotice("FINWATCH is not connected to a bank or mobile money account.")}>
              <Icon name="help" size={15} /><span>About sample data</span>
            </button>
          </div>

          <section className="summary-section" aria-label="Sample financial summary">
            <div className="summary-section-heading">
              <div><h2>Your snapshot</h2><span>Sample overview · {dateRange}</span></div>
              <button
                className="icon-button balance-visibility"
                aria-label={showBalances ? "Hide sample balances" : "Show sample balances"}
                onClick={() => setShowBalances((value) => !value)}
              >
                <Icon name="eye" size={17} />
              </button>
            </div>
            <div className="summary-grid">
              <SummaryCard title="Total balance" amount={showBalances ? "GH₵ 24,680.50" : "GH₵ ••••••"} change="8.2%" changeLabel="+8.2%" icon="wallet" tone="lime" footnote={<><span className="balance-sample-tag">DEMO</span> across sample accounts</>} />
              <SummaryCard title="Total income" amount={showBalances ? "GH₵ 18,420.00" : "GH₵ ••••••"} change="12.4%" changeLabel="+12.4%" icon="arrow-down" tone="blue" />
              <SummaryCard title="Total expenditure" amount={showBalances ? "GH₵ 6,842.30" : "GH₵ ••••••"} change="3.1%" changeLabel="−3.1%" icon="arrow-up" tone="orange" footnote={<><span className="trend-positive">↓ 3.1%</span> vs last month</>} />
              <SummaryCard title="Total savings" amount={showBalances ? "GH₵ 11,577.70" : "GH₵ ••••••"} change="5.6%" changeLabel="+5.6%" icon="cash" tone="purple" />
            </div>
          </section>

          <div className="dashboard-grid">
            <section className="panel chart-panel" id="insights" aria-labelledby="cashflow-title">
              <div className="panel-heading chart-heading">
                <div>
                  <p className="section-kicker">CASH FLOW</p>
                  <h2 id="cashflow-title">Income vs. expenses</h2>
                  <p className="panel-subtitle">A little more coming in than going out. Nice.</p>
                </div>
                <label className="select-wrap compact-select chart-range">
                  <span className="sr-only">Chart date range</span>
                  <select value={dateRange} onChange={(event) => setDateRange(event.target.value as DateRange)}>
                    <option>7 days</option>
                    <option>30 days</option>
                    <option>90 days</option>
                  </select>
                  <Icon name="chevron-down" size={14} />
                </label>
              </div>
              <div className="chart-total-row">
                <div className="chart-total"><span className="chart-total-dot income-dot" /><span>Income</span><strong>GH₵ {currentIncome.toLocaleString("en-GH")}</strong></div>
                <div className="chart-total"><span className="chart-total-dot expense-dot" /><span>Expenses</span><strong>GH₵ {currentExpenses.toLocaleString("en-GH")}</strong></div>
                <span className="chart-sample-label">SAMPLE</span>
              </div>
              <BalanceChart range={dateRange} />
              <div className="chart-footnote"><span><Icon name="activity" size={14} /> Sample cash flow</span><span>Illustrative figures only</span></div>
            </section>
            <ActivityOverview range={dateRange} onRangeChange={setDateRange} />
          </div>

          <div id="transactions" className="transactions-anchor">
            <TransactionsPanel
              transactions={visibleTransactions}
              filter={transactionFilter}
              onFilterChange={setTransactionFilter}
              onRecord={() => setRecordOpen(true)}
              search={search}
            />
          </div>

          <footer className="page-footer">
            <span>FINWATCH <span className="footer-dot">·</span> A more thoughtful way to see your money.</span>
            <span><span className="privacy-dot" /> Sample data only</span>
          </footer>
        </div>
      </main>

      {notice && <div className="toast-message" role="status"><Icon name="sparkles" size={16} />{notice}<button className="icon-button" aria-label="Dismiss message" onClick={() => setNotice("")}><Icon name="x" size={15} /></button></div>}
      {recordOpen && <RecordTransactionModal onClose={() => setRecordOpen(false)} onSubmit={addSampleTransaction} />}
    </div>
  );
}
