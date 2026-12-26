import type { FinancialAccount } from "../api/accountApi";
import type { CurrencySummary, DateRange } from "../api/dashboardApi";
import { formatDate, localDate } from "./dates";
import { addMoney, divideMoney, formatMoney, isZeroMoney, subtractMoney } from "./money";
import { monthName, monthRange, shiftMonth } from "./periods";

/** How many full months "usual" is worked out from. */
export const usualMonths = 3;
/** Smaller differences from usual are everyday variation, not worth pointing out. */
const notableShare = 0.2;
const maxAboveUsual = 2;

export interface Insight {
  id: string;
  icon: "activity" | "calendar" | "cash" | "shield" | "tag" | "trending";
  title: string;
  detail: string;
}

export interface InsightRanges {
  thisMonth: DateRange;
  /** Last month, up to the same day of the month as today. */
  samePoint: DateRange;
  usual: DateRange;
  year: DateRange;
}

export interface InsightFigures {
  thisMonth: CurrencySummary;
  samePoint: CurrencySummary | undefined;
  usual: CurrencySummary | undefined;
  year: CurrencySummary | undefined;
}

export function insightRanges(today = localDate()): InsightRanges {
  const month = today.slice(0, 7);
  const last = monthRange(shiftMonth(month, -1));
  const lastEnd = last.to ?? "";
  const sameDay = `${last.from.slice(0, 8)}${today.slice(8)}`;
  return {
    thisMonth: { from: `${month}-01` },
    samePoint: { from: last.from, to: sameDay < lastEnd ? sameDay : lastEnd },
    usual: { from: `${shiftMonth(month, -usualMonths)}-01`, to: lastEnd },
    year: { from: `${shiftMonth(month, -12)}-01`, to: lastEnd },
  };
}

/** "Usual" would mislead unless every one of those months has records. */
export function hasUsual(figures: InsightFigures): boolean {
  const months = figures.year?.series.slice(-usualMonths) ?? [];
  return months.length === usualMonths
    && months.every((month) => !isZeroMoney(month.income) || !isZeroMoney(month.expenses));
}

/** States only what the records show. Nothing here is a prediction or advice. */
export function findInsights(
  figures: InsightFigures, ranges: InsightRanges, accounts: FinancialAccount[],
): Insight[] {
  const { thisMonth, samePoint, usual, year } = figures;
  const money = (amount: string) => formatMoney(amount, thisMonth.currency);
  const insights: Insight[] = [];

  for (const account of accounts) {
    if (account.currency === thisMonth.currency && account.includeInTracking && account.status !== "ARCHIVED"
      && account.accountClass === "ASSET" && account.currentBalance.startsWith("-")) {
      insights.push({
        id: `below-zero-${account.id}`,
        icon: "shield",
        title: `${account.name} is below zero`,
        detail: `Your records put it at ${money(account.currentBalance)}. Check that nothing is missing or entered twice.`,
      });
    }
  }

  const spentThen = samePoint?.expenses ?? "0";
  if (!isZeroMoney(thisMonth.expenses) || !isZeroMoney(spentThen)) {
    const difference = subtractMoney(thisMonth.expenses, spentThen);
    const less = difference.startsWith("-");
    const same = isZeroMoney(difference);
    insights.push({
      id: "pace",
      icon: "activity",
      title: same
        ? "You have spent the same as this time last month"
        : `You have spent ${less ? "less" : "more"} than this time last month`,
      detail: `${money(thisMonth.expenses)} so far this month, and ${money(spentThen)} by ${formatDate(ranges.samePoint.to ?? "")}.${
        same ? "" : ` That is ${money(less ? difference.slice(1) : difference)} ${less ? "less" : "more"}.`}`,
    });
  }

  const top = thisMonth.spending.find((item) => item.categoryId !== null);
  if (top) {
    insights.push({
      id: "top-category",
      icon: "tag",
      title: `${top.categoryName} is your biggest category this month`,
      detail: `${money(top.amount)}, or ${top.percent}% of your expenses.`,
    });
  }

  if (usual && hasUsual(figures)) {
    const usualByCategory = new Map(usual.spending.map((item) =>
      [item.categoryId, divideMoney(item.amount, usualMonths)]));
    thisMonth.spending
      .flatMap((item) => {
        const average = usualByCategory.get(item.categoryId);
        if (item.categoryId === null || !average || isZeroMoney(average)) return [];
        const above = Number(subtractMoney(item.amount, average));
        return above >= Number(average) * notableShare ? [{ item, average, above }] : [];
      })
      .sort((first, second) => second.above - first.above)
      .slice(0, maxAboveUsual)
      .forEach(({ item, average }) => insights.push({
        id: `above-usual-${item.categoryId}`,
        icon: "trending",
        title: `${item.categoryName} is above your usual`,
        detail: `${money(item.amount)} so far this month. Your average for a whole month is ${money(average)}.`,
      }));

    if (!isZeroMoney(usual.income) || !isZeroMoney(usual.expenses)) {
      const overspent = usual.netCashFlow.startsWith("-");
      const months = `${monthName(ranges.usual.from.slice(0, 7), "short")} to ${monthName((ranges.usual.to ?? "").slice(0, 7), "short")}`;
      insights.push({
        id: "kept",
        icon: "cash",
        title: overspent
          ? "You spent more than you received"
          : `You kept ${Math.round((Number(usual.netCashFlow) / Number(usual.income)) * 100)}% of your income`,
        detail: `From ${months}, you received ${money(usual.income)} and spent ${money(usual.expenses)}.`,
      });
    }
  }

  const spendingMonths = year?.series.filter((month) => !isZeroMoney(month.expenses)) ?? [];
  if (spendingMonths.length >= usualMonths) {
    const highest = spendingMonths.reduce((best, month) =>
      Number(month.expenses) > Number(best.expenses) ? month : best);
    insights.push({
      id: "highest-month",
      icon: "calendar",
      title: `${monthName(highest.from.slice(0, 7))} was your highest-spending month`,
      detail: `${money(highest.expenses)}, the most in the last 12 full months.`,
    });
  }

  const uncategorised = thisMonth.spending.filter((item) => item.categoryId === null)
    .reduce((total, item) => addMoney(total, item.amount), "0");
  if (!isZeroMoney(uncategorised)) {
    insights.push({
      id: "no-category",
      icon: "tag",
      title: "Some spending has no category",
      detail: `${money(uncategorised)} this month. Choosing a category when you add an expense makes these insights more exact.`,
    });
  }
  return insights;
}
