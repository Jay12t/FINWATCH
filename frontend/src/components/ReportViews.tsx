import type { ReactNode } from "react";
import type {
  AccountActivity, AccountMovements, CurrencyReport, Report, ReportLine, ReportPoint, ReportSide,
} from "../api/reportApi";
import { addMoney, formatMoney, isZeroMoney } from "../utils/money";
import {
  accountName, cashFlowNote, changeNote, comparedName, lineName, movementLabels, netSaved, signedMoney,
} from "../utils/report";
import { BarList } from "./BarList";
import { FactList } from "./FactList";
import { FlowChart, type Measure } from "./FlowChart";
import { incomeAndExpenses } from "./IncomeExpenseChart";

export const reportViews = ["Summary", "Income", "Expenses", "Cash flow", "Accounts", "Savings"] as const;
export type ReportView = (typeof reportViews)[number];

interface ViewProps {
  report: Report;
  item: CurrencyReport;
  isPhone: boolean;
}

export function ReportContent({ view, ...props }: ViewProps & { view: ReportView }) {
  switch (view) {
    case "Summary":
      return <Summary {...props} />;
    case "Income":
      return <OneSide {...props} label="Income" lower="income" side={props.item.income} amount={(point) => point.income} />;
    case "Expenses":
      return <OneSide {...props} label="Expenses" lower="expenses" side={props.item.expenses} amount={(point) => point.expenses} />;
    case "Cash flow":
      return <CashFlow {...props} />;
    case "Accounts":
      return <Accounts {...props} />;
    case "Savings":
      return <Savings {...props} />;
  }
}

function Summary({ report, item, isPhone }: ViewProps) {
  const before = comparedName(report);
  return (
    <>
      <FlowTotals {...{ report, item, isPhone }}>
        {{ label: "Net savings", value: formatMoney(netSaved(item), item.currency), note: "Into goals, less taken out" }}
      </FlowTotals>
      <CashFlowChart {...{ report, item }} />
      <Lines
        before={before}
        currency={item.currency}
        empty="No expenses in this period."
        heading="Category"
        isPhone={isPhone}
        lines={item.expenses.categories}
        of="expenses"
        title="Spending by category"
      />
    </>
  );
}

function OneSide({ report, item, isPhone, side, label, lower, amount }: ViewProps & {
  side: ReportSide;
  label: string;
  lower: "income" | "expenses";
  amount: (point: ReportPoint) => string;
}) {
  const { currency } = item;
  const before = comparedName(report);
  const largest = side.categories.find((line) => !isZeroMoney(line.amount.amount));
  const shared = { before, currency, empty: `No ${lower} in this period.`, isPhone, of: lower };
  return (
    <>
      <Totals
        isPhone={isPhone}
        items={[
          { label, value: formatMoney(side.total.amount, currency), note: changeNote(side.total, currency, before) },
          ...(largest ? [{
            label: "Largest category",
            value: lineName(largest),
            note: `${formatMoney(largest.amount.amount, currency)}, ${largest.percent}% of ${lower}`,
          }] : []),
        ]}
      />
      <Panel title={`${label} over time`}>
        {isZeroMoney(side.total.amount) ? <p className="overview-empty">{shared.empty}</p> : (
          <FlowChart
            bars={[{ label, amount }]}
            currency={currency}
            name={`${label} over time`}
            series={item.series}
            step={report.step}
          />
        )}
      </Panel>
      <Lines {...shared} heading="Category" lines={side.categories} title={`${label} by category`} />
      <Lines {...shared} heading="Account" lines={side.accounts} title={`${label} by account`} />
    </>
  );
}

function CashFlow({ report, item, isPhone }: ViewProps) {
  return (
    <>
      <FlowTotals {...{ report, item, isPhone }} />
      <CashFlowChart {...{ report, item }} />
      <p className="field-hint">
        Net cash flow is income less expenses. Transfers between your accounts and savings moves are not counted.
      </p>
    </>
  );
}

const net: Measure<ReportPoint> = { label: "Net cash flow", amount: (point) => point.net };

function CashFlowChart({ report, item }: { report: Report; item: CurrencyReport }) {
  return (
    <Panel title="Income and expenses over time">
      {isZeroMoney(item.income.total.amount) && isZeroMoney(item.expenses.total.amount)
        ? <p className="overview-empty">No income or expenses in this period.</p>
        : (
          <FlowChart
            bars={incomeAndExpenses}
            currency={item.currency}
            figures={[net]}
            name="Income and expenses over time"
            series={item.series}
            step={report.step}
          />
        )}
    </Panel>
  );
}

function sum(...amounts: string[]): string {
  return amounts.reduce(addMoney, "0");
}

/** Every column of the table. Start and all of these add up to the end. */
const movementColumns: [string, (moved: AccountMovements) => string][] = [
  ["Income", (moved) => moved.income],
  ["Expenses", (moved) => moved.expenses],
  ["Transfers", (moved) => sum(moved.transfersIn, moved.transfersOut)],
  ["Savings", (moved) => sum(moved.fromSavings, moved.toSavings)],
  ["Other", (moved) => sum(moved.startingBalance, moved.corrections, moved.reversed)],
];

function Accounts({ report, item, isPhone }: ViewProps) {
  const { currency, balances } = item;
  const { accounts } = balances;
  const end = report.finished ? "End" : "Now";
  const money = (amount: string) => formatMoney(amount, currency);
  return (
    <>
      <Totals
        isPhone={isPhone}
        items={[
          { label: report.finished ? "Balance at the end" : "Balance now", value: money(balances.closing), note: "All tracked accounts" },
          { label: "Balance at the start", value: money(balances.opening), note: "Before the first day" },
          {
            label: "Change",
            value: signedMoney(addMoney(balances.closing, negated(balances.opening)), currency),
            note: "Includes transfers and savings",
          },
        ]}
      />
      {isPhone ? (
        <section aria-label="Account activity" className="report-accounts">
          {accounts.length === 0 && <p className="accounts-message">You had no {currency} accounts in this period.</p>}
          {accounts.map((account) => <AccountDetails {...{ account, currency, end }} key={account.id} />)}
        </section>
      ) : (
        <Panel title="Account activity">
          <Table
            empty={`You had no ${currency} accounts in this period.`}
            headings={["Account", "Start", ...movementColumns.map(([label]) => label), end]}
            rows={accounts.map((account) => ({
              id: account.id,
              cells: [accountName(account), money(account.opening),
                ...movementColumns.map(([, amount]) => {
                  const moved = amount(account.movements);
                  return isZeroMoney(moved) ? "—" : signedMoney(moved, currency);
                }), money(account.closing)],
            }))}
          />
        </Panel>
      )}
      <p className="field-hint">
        {!isPhone && "Other is starting balances, corrections and reversed records. "}
        {accounts.some((account) => account.removed) && "Removed accounts are not in the total balance."}
      </p>
    </>
  );
}

function AccountDetails({ account, currency, end }: { account: AccountActivity; currency: string; end: string }) {
  const moved = movementLabels
    .filter(([key]) => !isZeroMoney(account.movements[key]))
    .map(([key, label]): [string, string] => [label, signedMoney(account.movements[key], currency)]);
  return (
    <details className="surface-card">
      <summary><span>{accountName(account)}</span><strong>{formatMoney(account.closing, currency)}</strong></summary>
      <FactList
        facts={[["Start", formatMoney(account.opening, currency)], ...moved, [end, formatMoney(account.closing, currency)]]}
      />
    </details>
  );
}

function Savings({ report, item, isPhone }: ViewProps) {
  const { currency, savings, series } = item;
  const before = comparedName(report);
  const end = report.finished ? "End" : "Now";
  const money = (amount: string) => formatMoney(amount, currency);
  const moved = !isZeroMoney(savings.contributed.amount) || !isZeroMoney(savings.withdrawn.amount);
  return (
    <>
      <Totals
        isPhone={isPhone}
        items={[
          {
            label: report.finished ? "Saved at the end" : "Saved now",
            value: money(savings.closing),
            note: `${money(savings.opening)} at the start`,
          },
          { label: "Added", value: money(savings.contributed.amount), note: changeNote(savings.contributed, currency, before) },
          { label: "Taken out", value: money(savings.withdrawn.amount), note: changeNote(savings.withdrawn, currency, before) },
        ]}
      />
      <Panel title="Savings over time">
        {moved ? (
          <FlowChart
            bars={[
              { label: "Added", amount: (point) => point.contributed },
              { label: "Taken out", amount: (point) => point.withdrawn },
            ]}
            currency={currency}
            figures={[{ label: "Saved in total", amount: (point) => point.saved }]}
            name="Savings over time"
            series={series}
            step={report.step}
          />
        ) : <p className="overview-empty">Nothing was added or taken out in this period.</p>}
      </Panel>
      <Panel title="Goals">
        {isPhone && savings.goals.length > 0 ? (
          <BarList
            items={savings.goals.map((goal) => ({
              id: goal.id,
              name: goal.name,
              value: money(goal.closing),
              note: [
                `${goal.percentComplete}% of ${money(goal.targetAmount)}`,
                !isZeroMoney(goal.contributed) && `${money(goal.contributed)} added`,
                !isZeroMoney(goal.withdrawn) && `${money(goal.withdrawn)} taken out`,
              ].filter(Boolean).join(" · "),
              length: Math.min(100, Number(goal.percentComplete)),
            }))}
            label="Goals"
          />
        ) : (
          <Table
            empty={`You had no ${currency} savings goals in this period.`}
            headings={["Goal", "Start", "Added", "Taken out", end, "Target", "Reached"]}
            rows={savings.goals.map((goal) => ({
              id: goal.id,
              cells: [goal.name,
                ...[goal.opening, goal.contributed, goal.withdrawn, goal.closing, goal.targetAmount].map(money),
                `${goal.percentComplete}%`],
            }))}
          />
        )}
      </Panel>
    </>
  );
}

function negated(amount: string): string {
  return amount.startsWith("-") ? amount.slice(1) : `-${amount}`;
}

interface Total {
  label: string;
  value: string;
  note: string;
}

/** Net cash flow is what matters most, so a phone shows it first and large. */
function FlowTotals({ report, item, isPhone, children }: ViewProps & { children?: Total }) {
  const before = comparedName(report);
  const { currency, income, expenses, netCashFlow } = item;
  const flows = [
    { label: "Income", value: formatMoney(income.total.amount, currency), note: changeNote(income.total, currency, before) },
    { label: "Expenses", value: formatMoney(expenses.total.amount, currency), note: changeNote(expenses.total, currency, before) },
  ];
  const kept = { label: "Net cash flow", value: formatMoney(netCashFlow.amount, currency), note: cashFlowNote(item) };
  const change = changeNote(netCashFlow, currency, before);
  const last = children ?? (change && netCashFlow.change
    ? { label: "Change in net cash flow", value: signedMoney(netCashFlow.change, currency), note: `Compared with ${before}` }
    : null);
  return <Totals isPhone={isPhone} items={[...(isPhone ? [kept, ...flows] : [...flows, kept]), ...(last ? [last] : [])]} />;
}

/** On a phone the first one leads. */
function Totals({ items, isPhone }: { items: Total[]; isPhone: boolean }) {
  return (
    <dl className={isPhone ? "phone-balance" : "overview-stats"}>
      {items.map((item, index) => (
        <div
          className={!isPhone ? "surface-card"
            : index === 0 ? "phone-balance-total"
              : index === items.length - 1 && items.length % 2 === 0 ? "phone-report-wide" : undefined}
          key={item.label}
        >
          <dt>{item.label}</dt>
          <dd>{item.value}</dd>
          {item.note && (
            <dd className={!isPhone ? "overview-stat-note" : index === 0 ? "phone-balance-note" : "phone-report-change"}>
              {item.note}
            </dd>
          )}
        </div>
      ))}
    </dl>
  );
}

function Panel({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section aria-label={title} className="overview-panel surface-card">
      <div className="overview-panel-heading"><h2>{title}</h2></div>
      {children}
    </section>
  );
}

/** Categories or accounts, largest first. */
function Lines({ title, heading, lines, currency, before, empty, isPhone, of }: {
  title: string;
  heading: string;
  lines: ReportLine[];
  currency: string;
  before: string | null;
  empty: string;
  isPhone: boolean;
  of: "income" | "expenses";
}) {
  const share = (line: ReportLine) => line.percent === null ? "—" : `${line.percent}%`;
  const money = (amount: string | null) => amount === null ? "—" : formatMoney(amount, currency);
  const largest = Math.max(...lines.map((line) => Number(line.amount.amount)), 0);
  const id = (line: ReportLine) => line.id ?? "none";
  return (
    <Panel title={title}>
      {isPhone && lines.length > 0 ? (
        <BarList
          items={lines.map((line) => ({
            id: id(line),
            name: lineName(line),
            value: money(line.amount.amount),
            note: [
              !isZeroMoney(line.amount.amount) && `${share(line)} of ${of}`,
              line.amount.change !== null && changeNote(line.amount, currency, before),
            ].filter(Boolean).join(" · "),
            length: largest === 0 ? 0 : (Number(line.amount.amount) / largest) * 100,
          }))}
          label={title}
        />
      ) : (
        <Table
          empty={empty}
          headings={[heading, "Amount", "Share", ...(before ? [before, "Change"] : [])]}
          rows={lines.map((line) => ({
            id: id(line),
            cells: [lineName(line), money(line.amount.amount), share(line),
              ...(before ? [money(line.amount.before),
                line.amount.change === null ? "—" : signedMoney(line.amount.change, currency)] : [])],
          }))}
        />
      )}
    </Panel>
  );
}

function Table({ headings, rows, empty }: {
  headings: string[];
  rows: { id: string; cells: string[] }[];
  empty: string;
}) {
  if (rows.length === 0) return <p className="overview-empty">{empty}</p>;
  return (
    <div className="report-table">
      <table>
        <thead><tr>{headings.map((heading) => <th key={heading} scope="col">{heading}</th>)}</tr></thead>
        <tbody>
          {rows.map(({ id, cells: [name, ...values] }) => (
            <tr key={id}>
              <th scope="row">{name}</th>
              {values.map((value, index) => <td key={headings[index + 1]}>{value}</td>)}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
