import type { DateRange } from "../api/dashboardApi";
import { localDate } from "./dates";

/** How far back the Overview looks. Each one runs up to now, so the newest activity is always counted. */
export const chartPeriods = [
  { label: "1W", name: "1 week", days: 7 },
  { label: "1M", name: "1 month", days: 30 },
  { label: "3M", name: "3 months", days: 90 },
  { label: "1Y", name: "1 year", days: 365 },
] as const;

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
