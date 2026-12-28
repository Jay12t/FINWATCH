import type {
  AccountActivity, AccountMovements, Compared, CurrencyReport, Report, ReportLine,
} from "../api/reportApi";
import { addMoney, formatMoney, isZeroMoney, plainAmount } from "./money";
import { spanName } from "./reportPeriods";

export const movementLabels: [keyof AccountMovements, string][] = [
  ["startingBalance", "Starting balance"],
  ["income", "Income"],
  ["expenses", "Expenses"],
  ["transfersIn", "Transfers in"],
  ["transfersOut", "Transfers out"],
  ["fromSavings", "Taken from savings"],
  ["toSavings", "Moved to savings"],
  ["corrections", "Balance corrections"],
  ["reversed", "Reversed records"],
];

export function lineName(line: ReportLine): string {
  return `${line.name ?? "No category"}${line.removed ? " (removed)" : ""}`;
}

export function accountName(account: AccountActivity): string {
  return `${account.name}${account.removed ? " (removed)" : ""}`;
}

/** An amount with a plus sign when it is above zero. */
export function signedMoney(amount: string, currency: string): string {
  return `${amount.startsWith("-") || isZeroMoney(amount) ? "" : "+"}${formatMoney(amount, currency)}`;
}

/** "GHS 400.00 (25%) more than 1 to 10 Mar 2026", or an empty string without an earlier period. */
export function changeNote(compared: Compared, currency: string, before: string | null): string {
  if (before === null) return "";
  if (compared.change === null) return `No records by the end of ${before}`;
  if (isZeroMoney(compared.change)) return `Same as ${before}`;
  const less = compared.change.startsWith("-");
  const amount = formatMoney(less ? compared.change.slice(1) : compared.change, currency);
  const percent = compared.changePercent === null ? "" : ` (${compared.changePercent.replace("-", "")}%)`;
  return `${amount}${percent} ${less ? "less" : "more"} than ${before}`;
}

export function comparedName(report: Report): string | null {
  return report.comparedWith && spanName(report.comparedWith.from, report.comparedWith.to);
}

export function netSaved({ savings }: CurrencyReport): string {
  return addMoney(savings.contributed.amount, `-${savings.withdrawn.amount}`);
}

export function cashFlowNote(item: CurrencyReport): string {
  if (item.netCashFlow.amount.startsWith("-")) return "More went out than came in";
  return item.keptPercent === null ? "Income less expenses" : `You kept ${item.keptPercent}% of your income`;
}

/** The whole report for a spreadsheet, whichever part is on screen. */
export function reportRows(report: Report, item: CurrencyReport): string[][] {
  const plain = (amount: string | null) => amount === null ? "" : plainAmount(amount);
  const compared = (label: string, amount: Compared) =>
    [label, plain(amount.amount), plain(amount.before), plain(amount.change)];
  const lines = (title: string, items: ReportLine[]) => [
    [],
    [title, "Amount", "Earlier period", "Change", "Percent of total"],
    ...items.map((line) => [...compared(lineName(line), line.amount), line.percent ?? ""]),
  ];
  return [
    ["FINWATCH report"],
    ["Period", `${spanName(report.from, report.to)}${report.finished ? "" : " (not finished)"}`],
    ["Compared with", comparedName(report) ?? "Nothing"],
    ["Currency", item.currency],
    [],
    ["Summary", "Amount", "Earlier period", "Change"],
    compared("Income", item.income.total),
    compared("Expenses", item.expenses.total),
    compared("Net cash flow", item.netCashFlow),
    compared("Added to savings goals", item.savings.contributed),
    compared("Taken from savings goals", item.savings.withdrawn),
    ...lines("Income by category", item.income.categories),
    ...lines("Income by account", item.income.accounts),
    ...lines("Expenses by category", item.expenses.categories),
    ...lines("Expenses by account", item.expenses.accounts),
    [],
    ["From", "To", "Income", "Expenses", "Net cash flow", "Added to savings", "Taken from savings", "Saved in total"],
    ...item.series.map((point) => [point.from, point.to,
      ...[point.income, point.expenses, point.net, point.contributed, point.withdrawn, point.saved].map(plain)]),
    [],
    ["Account", "Start", ...movementLabels.map(([, label]) => label), report.finished ? "End" : "Now"],
    ...item.balances.accounts.map((account) => [accountName(account), plain(account.opening),
      ...movementLabels.map(([key]) => plain(account.movements[key])), plain(account.closing)]),
    [],
    ["Savings goal", "Start", "Added", "Taken out", report.finished ? "End" : "Now", "Target", "Percent complete"],
    ...item.savings.goals.map((goal) => [goal.name,
      ...[goal.opening, goal.contributed, goal.withdrawn, goal.closing, goal.targetAmount].map(plain),
      goal.percentComplete]),
  ];
}
