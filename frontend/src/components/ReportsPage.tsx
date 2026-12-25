import { useState } from "react";
import { getDashboard, type Dashboard } from "../api/dashboardApi";
import { downloadCsv } from "../utils/csv";
import { localDate } from "../utils/dates";
import { formatMoney, isZeroMoney, subtractMoney } from "../utils/money";
import { monthName, monthRange, shiftMonth } from "../utils/periods";
import { keptPercent, monthlyReport, reportRows, type ReportLine } from "../utils/report";
import { useIsPhone } from "../utils/useIsPhone";
import { useLoaded } from "../utils/useLoaded";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { IncomeExpenseChart } from "./IncomeExpenseChart";
import { Loading } from "./Loading";
import { PhoneMonthPicker } from "./PhoneMonthPicker";
import { PhoneReport } from "./PhoneReport";

const selectableMonths = 24;
const trendMonths = 12;

export function ReportsPage({ onOpenAccounts }: { onOpenAccounts: () => void }) {
  const thisMonth = localDate().slice(0, 7);
  const [month, setMonth] = useState(thisMonth);
  const [currency, setCurrency] = useState("");
  const isPhone = useIsPhone();
  const { data, error, retry } = useLoaded(month, async () => {
    const [current, previous, trend] = await Promise.all([
      getDashboard(monthRange(month)),
      getDashboard(monthRange(shiftMonth(month, -1))),
      getDashboard({ ...monthRange(month), from: `${shiftMonth(month, 1 - trendMonths)}-01` }),
    ]);
    return { current, previous, trend };
  }, "Your report could not be loaded.");

  if (data && data.current.totalAccounts === 0 && data.current.currencies.length === 0) {
    return (
      <EmptyState
        title="Start with your first account"
        description="Add an account and record your income and expenses. Your monthly reports will then appear here."
        kind="Reports"
      >
        <Button onClick={onOpenAccounts}>Add an account</Button>
      </EmptyState>
    );
  }

  const currencies = data?.current.currencies ?? [];
  const summary = currencies.find((item) => item.currency === currency) ?? currencies[0];
  const inCurrency = (dashboard: Dashboard) =>
    dashboard.currencies.find((item) => item.currency === summary?.currency);
  const report = data && summary ? monthlyReport(summary, inCurrency(data.previous)) : null;
  const trend = data && inCurrency(data.trend);
  const unfinished = month === thisMonth;
  const before = monthName(shiftMonth(month, -1));
  const months = Array.from({ length: selectableMonths }, (_, index) => shiftMonth(thisMonth, -index));

  const description = (
    <p className="accounts-description">
      {unfinished && `This month is not finished, so it is compared with all of ${before}. `}
      Transfers between your accounts and savings moves are not income or expenses.
      {data && data.current.excludedAccounts > 0 && " Accounts you exclude from tracking are left out."}
    </p>
  );
  const actions = report && (
    <div className="report-actions">
      <Button
        onClick={() => downloadCsv(
          `finwatch-report-${month}-${report.currency}.csv`,
          reportRows(report, monthName(month), unfinished),
        )}
        type="button"
        variant="secondary"
      >
        <Icon name="download" size={16} /> Download
      </Button>
      <Button onClick={() => window.print()} type="button" variant="secondary">Print</Button>
    </div>
  );
  const lastTwelveMonths = (
    <section aria-label="Last 12 months" className="overview-panel surface-card">
      <div className="overview-panel-heading"><h2>Last 12 months</h2></div>
      {trend && (!isZeroMoney(trend.income) || !isZeroMoney(trend.expenses))
        ? <IncomeExpenseChart key={`${month}:${trend.currency}`} summary={trend} />
        : <p className="overview-empty">No income or expenses in these 12 months.</p>}
    </section>
  );

  return (
    <section className="accounts-page report" aria-label="Monthly report">
      {isPhone ? (
        <div className="phone-report-controls report-controls">
          <PhoneMonthPicker month={month} months={months} onChange={setMonth} />
          {summary && currencies.length > 1 && (
            <div aria-label="Currency" className="phone-chips" role="group">
              {currencies.map((item) => (
                <button
                  aria-pressed={item.currency === summary.currency}
                  key={item.currency}
                  onClick={() => setCurrency(item.currency)}
                  type="button"
                >
                  {item.currency}
                </button>
              ))}
            </div>
          )}
        </div>
      ) : (
        <div className="overview-filters report-controls">
          <div className="form-field">
            <label className="field-label" htmlFor="report-month">Month</label>
            <select
              className="select-control"
              id="report-month"
              onChange={(event) => setMonth(event.target.value)}
              value={month}
            >
              {months.map((option) => (
                <option key={option} value={option}>{monthName(option)}</option>
              ))}
            </select>
          </div>
          {summary && currencies.length > 1 && (
            <div className="form-field">
              <label className="field-label" htmlFor="report-currency">Currency</label>
              <select
                className="select-control"
                id="report-currency"
                onChange={(event) => setCurrency(event.target.value)}
                value={summary.currency}
              >
                {currencies.map((item) => <option key={item.currency}>{item.currency}</option>)}
              </select>
            </div>
          )}
          {actions}
        </div>
      )}

      {error && (
        <div className="accounts-load-error" role="alert">
          <p>{error}</p>
          <Button onClick={retry} variant="secondary">Try again</Button>
        </div>
      )}
      {!data && !error && <Loading label="Loading your report…" />}
      {data && !report && (
        <EmptyState
          title="No tracked accounts"
          description="All your accounts are excluded from tracking. Include one to see its reports here."
          kind="Reports"
        >
          <Button onClick={onOpenAccounts}>Go to accounts</Button>
        </EmptyState>
      )}

      {data && report && (isPhone ? (
        <>
          <PhoneReport
            before={monthName(shiftMonth(month, -1), "short").split(" ")[0]}
            report={report}
            trend={lastTwelveMonths}
            unfinished={unfinished}
          />
          {description}
          <div className="report-controls">{actions}</div>
        </>
      ) : (
        <>
          <div>
            <h2 className="accounts-heading">{monthName(month)}</h2>
            {description}
          </div>

          <dl className="overview-stats">
            <Figure before={report.previousIncome} currency={report.currency} label="Income" month={before} now={report.income} />
            <Figure before={report.previousExpenses} currency={report.currency} label="Expenses" month={before} now={report.expenses} />
            <Stat
              label="Net cash flow"
              note={keptPercent(report) === null ? "Income less expenses" : `You kept ${keptPercent(report)}% of your income`}
              value={formatMoney(report.netCashFlow, report.currency)}
            />
            <Stat
              label="Added to savings"
              note="Into goals, less withdrawals"
              value={formatMoney(report.addedToSavings, report.currency)}
            />
          </dl>

          {lastTwelveMonths}

          <ReportTable
            currency={report.currency}
            empty="No expenses in this month or the one before."
            headings={["Category", monthName(month, "short"), monthName(shiftMonth(month, -1), "short"), "Change"]}
            lines={report.categories}
            order="now-first"
            title="Spending by category"
          />
          <ReportTable
            currency={report.currency}
            empty={`You had no ${report.currency} accounts in this month.`}
            headings={["Account", "Start", unfinished ? "Now" : "End", "Change"]}
            lines={report.accounts}
            order="before-first"
            title="Account balances"
          />
        </>
      ))}
    </section>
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

function Figure({ label, now, before, currency, month }: {
  label: string;
  now: string;
  before: string;
  currency: string;
  month: string;
}) {
  const change = subtractMoney(now, before);
  const less = change.startsWith("-");
  const percent = isZeroMoney(before) ? "" : ` (${Math.abs(Math.round((Number(change) / Number(before)) * 100))}%)`;
  const note = isZeroMoney(change)
    ? `Same as ${month}`
    : `${formatMoney(less ? change.slice(1) : change, currency)}${percent} ${less ? "less" : "more"} than ${month}`;
  return <Stat label={label} note={note} value={formatMoney(now, currency)} />;
}

function ReportTable({ title, headings, lines, currency, empty, order }: {
  title: string;
  headings: [name: string, first: string, second: string, change: string];
  lines: ReportLine[];
  currency: string;
  empty: string;
  order: "now-first" | "before-first";
}) {
  const money = (amount: string | null) => amount === null ? "—" : formatMoney(amount, currency);
  return (
    <section aria-label={title} className="overview-panel surface-card">
      <div className="overview-panel-heading"><h2>{title}</h2></div>
      {lines.length === 0 ? <p className="overview-empty">{empty}</p> : (
        <div className="report-table">
          <table>
            <thead><tr>{headings.map((heading) => <th key={heading} scope="col">{heading}</th>)}</tr></thead>
            <tbody>
              {lines.map((line) => (
                <tr key={line.id}>
                  <th scope="row">{line.name}</th>
                  <td>{money(order === "now-first" ? line.now : line.before)}</td>
                  <td>{money(order === "now-first" ? line.before : line.now)}</td>
                  <td>
                    {line.change !== null && !line.change.startsWith("-") && !isZeroMoney(line.change) && "+"}
                    {money(line.change)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
