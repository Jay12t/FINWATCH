import type { Comparison, PeriodType, ReportRequest } from "../api/reportApi";
import { formatDate, localDate } from "./dates";
import { monthName, shiftMonth } from "./periods";

export type PeriodChoice = PeriodType | "LAST_12_MONTHS";
export type SteppedPeriod = Exclude<PeriodType, "CUSTOM">;

export const periodChoices: [PeriodChoice, string][] = [
  ["DAY", "Day"],
  ["WEEK", "Week"],
  ["MONTH", "Month"],
  ["QUARTER", "Quarter"],
  ["YEAR", "Year"],
  ["LAST_12_MONTHS", "Last 12 months"],
  ["CUSTOM", "Chosen dates"],
];

/** How many periods can be stepped back through. Older ones are reached with chosen dates. */
const listed: Record<SteppedPeriod, number> = { DAY: 60, WEEK: 53, MONTH: 36, QUARTER: 20, YEAR: 10 };
const maxYears = 5;

export function isStepped(choice: PeriodChoice): choice is SteppedPeriod {
  return choice !== "CUSTOM" && choice !== "LAST_12_MONTHS";
}

function shiftDays(day: string, days: number): string {
  const date = new Date(`${day}T00:00:00Z`);
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
}

/** The first day of the period around `day`. Weeks start on Monday, as on the server. */
export function periodStart(type: SteppedPeriod, day: string): string {
  switch (type) {
    case "DAY":
      return day;
    case "WEEK":
      return shiftDays(day, -((new Date(`${day}T00:00:00Z`).getUTCDay() + 6) % 7));
    case "MONTH":
      return `${day.slice(0, 7)}-01`;
    case "QUARTER": {
      const month = Number(day.slice(5, 7));
      return `${day.slice(0, 4)}-${String(month - ((month - 1) % 3)).padStart(2, "0")}-01`;
    }
    case "YEAR":
      return `${day.slice(0, 4)}-01-01`;
  }
}

function shiftPeriod(type: SteppedPeriod, start: string, by: number): string {
  switch (type) {
    case "DAY":
      return shiftDays(start, by);
    case "WEEK":
      return shiftDays(start, 7 * by);
    case "MONTH":
      return `${shiftMonth(start.slice(0, 7), by)}-01`;
    case "QUARTER":
      return `${shiftMonth(start.slice(0, 7), 3 * by)}-01`;
    case "YEAR":
      return `${shiftMonth(start.slice(0, 7), 12 * by)}-01`;
  }
}

/** First days, newest first. The first one is the current period. */
export function recentPeriods(type: SteppedPeriod): string[] {
  const current = periodStart(type, localDate());
  return Array.from({ length: listed[type] }, (_, index) => shiftPeriod(type, current, -index));
}

export function periodName(type: SteppedPeriod, start: string): string {
  return spanName(start, shiftDays(shiftPeriod(type, start, 1), -1));
}

/** "March 2026", "Jan to Mar 2026", "2026" or "1 to 10 Mar 2026". Both days are included. */
export function spanName(from: string, to: string): string {
  if (from === to) return formatDate(from);
  const nextDay = shiftDays(to, 1);
  if (from.endsWith("-01") && nextDay.endsWith("-01")) {
    const [first, last] = [from.slice(0, 7), to.slice(0, 7)];
    if (first === last) return monthName(first);
    if (first.slice(0, 4) !== last.slice(0, 4)) return `${monthName(first, "short")} to ${monthName(last, "short")}`;
    if (first.endsWith("-01") && last.endsWith("-12")) return first.slice(0, 4);
    return `${monthName(first, "short").split(" ")[0]} to ${monthName(last, "short")}`;
  }
  const [day, month, year] = formatDate(from).split(" ");
  const end = formatDate(to);
  const [, endMonth, endYear] = end.split(" ");
  if (year !== endYear) return `${day} ${month} ${year} to ${end}`;
  return month === endMonth ? `${day} to ${end}` : `${day} ${month} to ${end}`;
}

export interface ChosenDates {
  from: string;
  to: string;
}

/** Why the dates cannot be used, or an empty string. The server checks them again. */
export function datesProblem({ from, to }: ChosenDates): string {
  if (!from || !to) return "Choose both dates.";
  if (from > to) return "The first date must not be after the last one.";
  if (to > localDate()) return "Choose dates that are not in the future.";
  if (from < "1970-01-01") return "Choose dates from 1970 onwards.";
  if (from < `${Number(to.slice(0, 4)) - maxYears}${to.slice(4)}`) return `Choose up to ${maxYears} years.`;
  return "";
}

export function reportRequest(
  choice: PeriodChoice, start: string, dates: ChosenDates, compare: Comparison,
): ReportRequest {
  const today = localDate();
  if (choice === "CUSTOM") return { period: "CUSTOM", ...dates, compare };
  if (choice === "LAST_12_MONTHS") {
    return { period: "CUSTOM", from: `${shiftMonth(today.slice(0, 7), -11)}-01`, to: today, step: "MONTH", compare };
  }
  // The person's own today, which can be a day ahead of the server's.
  return { period: choice, date: start === periodStart(choice, today) ? today : start, compare };
}
