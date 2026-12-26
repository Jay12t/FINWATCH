import type { DateRange } from "../api/dashboardApi";
import { localDate } from "./dates";

export const periodLabels = {
  today: "Today",
  last7: "Last 7 days",
  last30: "Last 30 days",
  last90: "Last 90 days",
  thisMonth: "This month",
  previousMonth: "Previous month",
  custom: "Custom dates",
} as const;

export type Period = keyof typeof periodLabels;

function firstOfMonth(isoDate: string): string {
  return `${isoDate.slice(0, 8)}01`;
}

function dayBefore(isoDate: string): string {
  const [year, month, day] = isoDate.split("-").map(Number);
  return new Date(Date.UTC(year, month - 1, day - 1)).toISOString().slice(0, 10);
}

/** Months are "YYYY-MM" strings. */
export function shiftMonth(month: string, months: number): string {
  const [year, number] = month.split("-").map(Number);
  return new Date(Date.UTC(year, number - 1 + months, 1)).toISOString().slice(0, 7);
}

export function monthName(month: string, length: "long" | "short" = "long"): string {
  const [year, number] = month.split("-").map(Number);
  return new Date(year, number - 1, 1).toLocaleDateString("en-GB", { month: length, year: "numeric" });
}

/** The whole month, or up to now when it is the current one. */
export function monthRange(month: string): DateRange {
  const from = `${month}-01`;
  return month === localDate().slice(0, 7) ? { from } : { from, to: dayBefore(`${shiftMonth(month, 1)}-01`) };
}

/** Periods that end today have no end date, so the newest activity is always counted. */
export function rangeFor(period: Exclude<Period, "custom">): DateRange {
  switch (period) {
    case "today":
      return { from: localDate() };
    case "last7":
      return { from: localDate(-6) };
    case "last30":
      return { from: localDate(-29) };
    case "last90":
      return { from: localDate(-89) };
    case "thisMonth":
      return { from: firstOfMonth(localDate()) };
    case "previousMonth": {
      const to = dayBefore(firstOfMonth(localDate()));
      return { from: firstOfMonth(to), to };
    }
  }
}

/** Returns the range, or a message explaining what to correct. */
export function customRange(from: string, to: string): DateRange | string {
  if (!from || !to) return "Choose a start date and an end date.";
  if (from > to) return "The start date must not be after the end date.";
  if (to > localDate()) return "Choose dates that are not in the future.";
  return to === localDate() ? { from } : { from, to };
}
