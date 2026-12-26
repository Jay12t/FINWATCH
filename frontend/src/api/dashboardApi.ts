import { ApiError, apiJson } from "./client";
import type { SavingsGoalStatus } from "./savingsApi";

/** All amounts and percentages are calculated by the server and stay decimal strings. */
export interface FlowPoint {
  from: string;
  to: string;
  income: string;
  expenses: string;
}

/** The total balance when a step began and ended, and the most and least it reached between. */
export interface Candle {
  from: string;
  to: string;
  open: string;
  high: string;
  low: string;
  close: string;
}

export interface CategorySpending {
  categoryId: string | null;
  categoryName: string | null;
  amount: string;
  percent: string;
}

export interface AccountBalance {
  id: string;
  name: string;
  type: string;
  balance: string;
  percent: string | null;
}

export interface CurrencySummary {
  currency: string;
  balance: string;
  income: string;
  expenses: string;
  netCashFlow: string;
  saved: string;
  step: "DAY" | "WEEK" | "MONTH";
  series: FlowPoint[];
  /** Empty for a period that has ended. */
  candles: Candle[];
  spending: CategorySpending[];
  accounts: AccountBalance[];
}

export interface GoalProgress {
  id: string;
  name: string;
  status: SavingsGoalStatus;
  currency: string;
  savedAmount: string;
  targetAmount: string;
  percentComplete: string;
}

export interface Dashboard {
  from: string;
  to: string | null;
  totalAccounts: number;
  activeAccounts: number;
  excludedAccounts: number;
  activeGoals: number;
  currencies: CurrencySummary[];
  goals: GoalProgress[];
}

/** Inclusive dates. `to` is left out for a period that runs up to now. */
export interface DateRange {
  from: string;
  to?: string;
}

export async function getDashboard(range: DateRange): Promise<Dashboard> {
  const parameters = new URLSearchParams({ from: range.from });
  if (range.to) parameters.set("to", range.to);
  const dashboard = await apiJson<Dashboard>(`/api/v1/dashboard?${parameters}`);
  if (!Array.isArray(dashboard?.currencies) || !Array.isArray(dashboard.goals)
    || dashboard.currencies.some((item) => typeof item.balance !== "string" || !Array.isArray(item.series) || !Array.isArray(item.candles))) {
    throw new ApiError(502, "FINWATCH returned an invalid overview.");
  }
  return dashboard;
}
