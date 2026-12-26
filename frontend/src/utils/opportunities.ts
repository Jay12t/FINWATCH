import type { CurrencySummary, GoalProgress } from "../api/dashboardApi";
import { addMoney, divideMoney, formatMoney, isZeroMoney, subtractMoney } from "./money";

export interface Opportunity {
  id: string;
  icon: "cash" | "tag";
  title: string;
  detail: string;
}

/** Whole percent, never rounded up to "all of it". */
function percentOf(part: string, whole: string): string {
  const percent = Math.floor((Number(part) / Number(whole)) * 100);
  return percent < 1 ? "less than 1%" : `${percent}%`;
}

/** Sums on the person's own records: what this period's money could have done. Never a forecast or advice. */
export function findOpportunities(summary: CurrencySummary, goals: GoalProgress[]): Opportunity[] {
  const money = (amount: string) => formatMoney(amount, summary.currency);
  const goal = goals.find((item) => item.status === "ACTIVE" && item.currency === summary.currency
    && Number(item.targetAmount) > Number(item.savedAmount));
  const missing = goal && subtractMoney(goal.targetAmount, goal.savedAmount);
  const towardsGoal = (amount: string) => {
    if (!goal || !missing) return "";
    return Number(amount) >= Number(missing)
      ? ` That covers the ${money(missing)} ${goal.name} still needs.`
      : ` That is ${percentOf(amount, missing)} of the ${money(missing)} ${goal.name} still needs.`;
  };
  const found: Opportunity[] = [];

  const kept = summary.netCashFlow;
  if (!isZeroMoney(kept) && !kept.startsWith("-")) {
    found.push({
      id: "kept",
      icon: "cash",
      title: `You kept ${money(kept)}`,
      detail: `You received more than you spent in this period.${towardsGoal(kept) || " A savings goal would give it a purpose."}`,
    });
  }

  const top = summary.spending.find((item) => item.categoryId !== null);
  const tenth = top ? divideMoney(top.amount, 10) : "0";
  if (top && !isZeroMoney(tenth)) {
    found.push({
      id: "top-category",
      icon: "tag",
      title: `10% less on ${top.categoryName} would have left you ${money(tenth)}`,
      detail: `You spent ${money(addMoney(top.amount, "0"))} on it, more than on any other category.${towardsGoal(tenth)}`,
    });
  }
  return found;
}
