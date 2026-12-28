import { ApiError, apiJson } from "./client";
import type { CurrencySummary } from "./dashboardApi";
import type { SavingsGoalStatus } from "./savingsApi";

export type PeriodType = "DAY" | "WEEK" | "MONTH" | "QUARTER" | "YEAR" | "CUSTOM";
export type Comparison = "PREVIOUS" | "YEAR_BEFORE" | "NONE";

/** An amount, and the same amount in the earlier period. The last three are null when there is none. */
export interface Compared {
  amount: string;
  before: string | null;
  change: string | null;
  changePercent: string | null;
}

export interface ReportLine {
  /** Null for transactions without a category. */
  id: string | null;
  name: string | null;
  /** The account was removed since. */
  removed: boolean;
  amount: Compared;
  percent: string | null;
}

export interface ReportSide {
  total: Compared;
  categories: ReportLine[];
  accounts: ReportLine[];
}

export interface ReportPoint {
  from: string;
  to: string;
  income: string;
  expenses: string;
  net: string;
  contributed: string;
  withdrawn: string;
  saved: string;
}

/** Money going out is negative. */
export interface AccountMovements {
  income: string;
  expenses: string;
  transfersIn: string;
  transfersOut: string;
  toSavings: string;
  fromSavings: string;
  startingBalance: string;
  corrections: string;
  reversed: string;
}

export interface AccountActivity {
  id: string;
  name: string;
  removed: boolean;
  opening: string;
  movements: AccountMovements;
  closing: string;
}

export interface GoalActivity {
  id: string;
  name: string;
  status: SavingsGoalStatus;
  targetAmount: string;
  opening: string;
  contributed: string;
  withdrawn: string;
  closing: string;
  percentComplete: string;
}

export interface CurrencyReport {
  currency: string;
  compared: boolean;
  income: ReportSide;
  expenses: ReportSide;
  netCashFlow: Compared;
  keptPercent: string | null;
  series: ReportPoint[];
  balances: { opening: string; closing: string; accounts: AccountActivity[] };
  savings: { opening: string; contributed: Compared; withdrawn: Compared; closing: string; goals: GoalActivity[] };
}

/** All amounts and percentages are calculated by the server and stay decimal strings. */
export interface Report {
  period: PeriodType;
  from: string;
  /** The last day of the whole period, which can still be ahead. */
  to: string;
  /** The last day that has come so far. */
  end: string;
  finished: boolean;
  comparedWith: { from: string; to: string } | null;
  step: CurrencySummary["step"];
  currencies: CurrencyReport[];
}

export interface ReportRequest {
  period: PeriodType;
  /** Any day in a calendar period. */
  date?: string;
  /** Both are needed for a CUSTOM period. */
  from?: string;
  to?: string;
  step?: CurrencySummary["step"];
  compare: Comparison;
}

export async function getReport(request: ReportRequest): Promise<Report> {
  const report = await apiJson<Report>(`/api/v1/reports?${new URLSearchParams({ ...request })}`);
  if (!Array.isArray(report?.currencies) || report.currencies.some((item) =>
    typeof item.netCashFlow?.amount !== "string" || !Array.isArray(item.series)
    || !Array.isArray(item.balances?.accounts) || !Array.isArray(item.savings?.goals))) {
    throw new ApiError(502, "FINWATCH returned an invalid report.");
  }
  return report;
}
