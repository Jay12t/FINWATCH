import type { ReactNode } from "react";
import { formatMoney, isZeroMoney, subtractMoney } from "../utils/money";
import { keptPercent, type MonthlyReport } from "../utils/report";
import { BarList } from "./BarList";
import { Icon } from "./Icon";

/** The month as a short story: what was kept, what came in and went out, then where it went. */
export function PhoneReport({ report, before, unfinished, trend }: {
  report: MonthlyReport;
  /** Short name of the month before, such as "Nov". */
  before: string;
  unfinished: boolean;
  trend: ReactNode;
}) {
  const money = (amount: string) => formatMoney(amount, report.currency);
  const kept = keptPercent(report);
  // Part of a month against a whole one is not a fair race, so say so.
  const compared = unfinished ? `all of ${before}` : before;
  const largest = Math.max(...report.categories.map((line) => Number(line.now)), 0);

  function difference(change: string): string {
    if (isZeroMoney(change)) return `same as ${compared}`;
    const less = change.startsWith("-");
    return `${money(less ? change.slice(1) : change)} ${less ? "less" : "more"} than ${compared}`;
  }

  return (
    <>
      <dl className="phone-balance">
        <div className="phone-balance-total">
          <dt>Net cash flow{unfinished && " so far"}</dt>
          <dd>{money(report.netCashFlow)}</dd>
          <dd className="phone-balance-note">
            {kept !== null
              ? `You kept ${kept}% of your income`
              : report.netCashFlow.startsWith("-") ? "More went out than came in" : "Income less expenses"}
          </dd>
        </div>
        <div>
          <dt><Icon name="arrow-down" size={14} />Income</dt>
          <dd>{money(report.income)}</dd>
          <dd className="phone-report-change">{shortChange(report.income, report.previousIncome, compared)}</dd>
        </div>
        <div>
          <dt><Icon name="arrow-up" size={14} />Expenses</dt>
          <dd>{money(report.expenses)}</dd>
          <dd className="phone-report-change">{shortChange(report.expenses, report.previousExpenses, compared)}</dd>
        </div>
        <div className="phone-report-savings">
          <dt><Icon name="cash" size={14} />Added to savings</dt>
          <dd>{money(report.addedToSavings)}</dd>
        </div>
      </dl>

      <section aria-label="Spending by category" className="overview-panel surface-card">
        <div className="overview-panel-heading"><h2>Spending by category</h2></div>
        {report.categories.length === 0 ? (
          <p className="overview-empty">No expenses in this month or the one before.</p>
        ) : (
          <BarList
            items={report.categories.map((line) => ({
              id: line.id,
              name: line.name,
              value: money(line.now),
              note: [
                !isZeroMoney(line.now) && `${line.percent}% of expenses`,
                difference(line.change ?? "0"),
              ].filter(Boolean).join(" · "),
              length: largest === 0 ? 0 : (Number(line.now) / largest) * 100,
            }))}
            label="Spending by category"
          />
        )}
      </section>

      {trend}

      <section aria-label="Account balances" className="phone-days phone-report-accounts">
        <h3>Account balances</h3>
        {report.accounts.length === 0 ? (
          <p className="accounts-message">You had no {report.currency} accounts in this month.</p>
        ) : (
          <ul className="surface-card">
            {report.accounts.map((line) => (
              <li className="phone-record" key={line.id}>
                <span className="phone-record-text">
                  <strong>{line.name}</strong>
                  <span>{line.before === null ? "New this month" : `Started at ${money(line.before)}`}</span>
                </span>
                <span className="phone-record-amount">
                  {money(line.now)}
                  {line.change !== null && (
                    <small>
                      {isZeroMoney(line.change)
                        ? "No change"
                        : `${line.change.startsWith("-") ? "" : "+"}${money(line.change)}`}
                    </small>
                  )}
                </span>
              </li>
            ))}
          </ul>
        )}
        {report.accounts.length > 0 && (
          <p className="field-hint">Balances {unfinished ? "now" : "at the end of the month"}.</p>
        )}
      </section>
    </>
  );
}

function shortChange(now: string, previous: string, before: string): string {
  const change = subtractMoney(now, previous);
  if (isZeroMoney(change)) return `Same as ${before}`;
  if (isZeroMoney(previous)) return `None in ${before}`;
  const less = change.startsWith("-");
  const percent = Math.abs(Math.round((Number(change) / Number(previous)) * 100));
  return percent === 0 ? `About the same as ${before}` : `${percent}% ${less ? "less" : "more"} than ${before}`;
}
