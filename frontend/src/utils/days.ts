import { formatDate, localDate } from "./dates";

export function dayName(date: string): string {
  if (date === localDate()) return "Today";
  return date === localDate(-1) ? "Yesterday" : formatDate(date);
}

/** Puts neighbouring records of one day together. The server already sends them newest day first. */
export function groupByDay<T extends { occurredOn: string }>(records: T[]): { date: string; items: T[] }[] {
  const days: { date: string; items: T[] }[] = [];
  for (const record of records) {
    const last = days[days.length - 1];
    if (last?.date === record.occurredOn) last.items.push(record);
    else days.push({ date: record.occurredOn, items: [record] });
  }
  return days;
}
