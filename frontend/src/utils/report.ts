import type { CurrencySummary } from "../api/dashboardApi";
import { isZeroMoney, plainAmount, subtractMoney } from "./money";

export interface ReportLine {
  id: string;
  name: string;
  /** Null when the account did not exist yet, so nothing is known. */
  before: string | null;
  now: string;
  change: string | null;
}

export interface MonthlyReport {
  currency: string;
  income: string;
  expenses: string;
  netCashFlow: string;
  /** What went into savings goals during the month, less what came out. */
  addedToSavings: string;
  previousIncome: string;
  previousExpenses: string;
  previousNetCashFlow: string;
  categories: (ReportLine & { percent: string })[];
  accounts: ReportLine[];
}

const nothing = "0";

/**
 * Compares two months that the server calculated. The balances at the end of the previous month
 * are the opening balances of this one.
 */
export function monthlyReport(month: CurrencySummary, previous: CurrencySummary | undefined): MonthlyReport {
  const key = (categoryId: string | null) => categoryId ?? "none";
  const earlierSpending = new Map((previous?.spending ?? []).map((item) => [key(item.categoryId), item]));
  const categories = month.spending.map((item) => {
    const before = earlierSpending.get(key(item.categoryId))?.amount ?? nothing;
    earlierSpending.delete(key(item.categoryId));
    return {
      id: key(item.categoryId),
      name: item.categoryName ?? "No category",
      before,
      now: item.amount,
      change: subtractMoney(item.amount, before),
      percent: item.percent,
    };
  });
  for (const [id, item] of earlierSpending) {
    categories.push({
      id,
      name: item.categoryName ?? "No category",
      before: item.amount,
      now: nothing,
      change: subtractMoney(nothing, item.amount),
      percent: nothing,
    });
  }

  const opening = new Map((previous?.accounts ?? []).map((account) => [account.id, account.balance]));
  return {
    currency: month.currency,
    income: month.income,
    expenses: month.expenses,
    netCashFlow: month.netCashFlow,
    addedToSavings: subtractMoney(month.saved, previous?.saved ?? nothing),
    previousIncome: previous?.income ?? nothing,
    previousExpenses: previous?.expenses ?? nothing,
    previousNetCashFlow: previous?.netCashFlow ?? nothing,
    categories,
    accounts: month.accounts.map((account) => {
      const before = opening.get(account.id) ?? null;
      return {
        id: account.id,
        name: account.name,
        before,
        now: account.balance,
        change: before === null ? null : subtractMoney(account.balance, before),
      };
    }),
  };
}

/** The share of income that was not spent, or null when that would mean nothing. */
export function keptPercent(report: MonthlyReport): number | null {
  if (isZeroMoney(report.income) || report.netCashFlow.startsWith("-")) return null;
  return Math.round((Number(report.netCashFlow) / Number(report.income)) * 100);
}

export function reportRows(report: MonthlyReport, monthName: string, unfinished: boolean): string[][] {
  const plain = (amount: string | null) => amount === null ? "" : plainAmount(amount);
  return [
    ["FINWATCH monthly report"],
    ["Month", unfinished ? `${monthName} (not finished)` : monthName],
    ["Currency", report.currency],
    [],
    ["Summary", "This month", "Month before", "Change"],
    ...([
      ["Income", report.income, report.previousIncome],
      ["Expenses", report.expenses, report.previousExpenses],
      ["Net cash flow", report.netCashFlow, report.previousNetCashFlow],
    ].map(([label, now, before]) => [label, plain(now), plain(before), plain(subtractMoney(now, before))])),
    ["Added to savings goals", plain(report.addedToSavings)],
    [],
    ["Spending by category", "This month", "Month before", "Change", "Percent of expenses"],
    ...report.categories.map((line) => 
      [line.name, plain(line.now), plain(line.before), plain(line.change), line.percent]),
    [],
    ["Account", "Start of month", unfinished ? "Now" : "End of month", "Change"],
    ...report.accounts.map((line) => 
      [line.name, plain(line.before), plain(line.now), plain(line.change)]),
  ];
}
