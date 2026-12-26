import type { EntryType } from "../../api/transactionApi";
import { subtractMoney } from "../money";
import type { Table } from "./tables";

/** What a column of a statement holds. */
export type Role =
  | "date" | "description" | "in" | "out" | "amount" | "side" | "balance" | "balanceBefore"
  | "type" | "reference" | "from" | "to";
export type Columns = Partial<Record<Role, number>>;
export type DateOrder = "dmy" | "mdy";

export interface StatementLine {
  occurredOn: string;
  type: EntryType;
  /** A positive decimal string. */
  amount: string;
  description: string;
  /** False when the statement did not say whether money came in or went out. */
  sure: boolean;
  /** The line as printed, which identifies it even after the person renames it. */
  source: string;
}

export interface ReadStatement {
  lines: StatementLine[];
  /** Dated lines without an amount that could be read. */
  leftOut: number;
  closingBalance: string | null;
  /** True when day and month could be either way round on every date. */
  unclearDates: boolean;
}

const headings: [Role, RegExp][] = [
  ["side", /\b(dr|debit) (or )?(cr|credit)\b|\b(cr|credit) (or )?(dr|debit)\b|^(dr|cr)$|^direction$|^sign$/],
  ["balanceBefore", /\bbal(ance)? (before|b f)\b|\b(opening|previous) bal/],
  ["balance", /\bbal(ance)?\b/],
  ["date", /\bdate\b|^time$|^timestamp$/],
  ["in", /\bcredits?\b|\b(money|paid|amount|cash) in\b|\bdeposits?\b|\breceipts?\b|\blodgements?\b/],
  ["out", /\bdebits?\b|\b(money|paid|amount|cash) out\b|\bwithdrawals?\b|\bpayments?\b/],
  ["from", /^from name\b|^sender\b|^from$/],
  ["to", /^to name\b|^receiver\b|^recipient\b|^beneficiary\b|^to$/],
  ["description", /\bnarrations?\b|\bdescriptions?\b|\bdetails?\b|\bparticulars\b|\bremarks?\b|\bnarrative\b|^transaction$/],
  ["type", /\btype\b/],
  ["reference", /\bref(erence)?\b/],
  ["amount", /\bamount\b|^value$/],
];

function plain(heading: string): string {
  return heading.toLowerCase().replace(/[^a-z]+/g, " ").trim();
}

/** Returns null unless the row names a date and at least one column of money. */
export function columnsFrom(row: string[]): Columns | null {
  const columns: Columns = {};
  row.forEach((cell, index) => {
    if (cell.length > 60) return;
    const heading = plain(cell);
    const role = headings.find(([, pattern]) => pattern.test(heading))?.[0];
    // "Value date" is when the money counts for interest, so any other date is preferred.
    if (role && (columns[role] === undefined || (role === "date" && plain(row[columns.date!]) === "value date"))) {
      columns[role] = index;
    }
  });
  return usable(columns) ? columns : null;
}

export function usable(columns: Columns): boolean {
  return columns.date !== undefined
    && (columns.amount !== undefined || columns.in !== undefined || columns.out !== undefined);
}

export function findColumns(table: Table): { columns: Columns; firstRow: number } | null {
  for (let index = 0; index < Math.min(table.length, 80); index++) {
    const columns = columnsFrom(table[index]);
    if (columns) return { columns, firstRow: index + 1 };
  }
  return null;
}

const months = ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"];

function isoDate(year: string, month: number, day: string): string | null {
  const fullYear = year.length === 2 ? 2000 + Number(year) : Number(year);
  const date = new Date(Date.UTC(fullYear, month - 1, Number(day)));
  if (fullYear < 1900 || date.getUTCMonth() !== month - 1 || date.getUTCDate() !== Number(day)) return null;
  return date.toISOString().slice(0, 10);
}

/** Reads the date at the start of a cell and ignores a time after it. */
export function parseDate(text: string, order: DateOrder = "dmy"): string | null {
  const value = text.trim();
  let match = /^(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})(?!\d)/.exec(value);
  if (match) return isoDate(match[1], Number(match[2]), match[3]);
  match = /^(\d{1,2})[-/. ](\d{1,2})[-/. ](\d{4}|\d{2})(?!\d)/.exec(value);
  if (match) {
    return order === "dmy" ? isoDate(match[3], Number(match[2]), match[1]) : isoDate(match[3], Number(match[1]), match[2]);
  }
  match = /^(\d{1,2})(?:st|nd|rd|th)?[-/. ]*([a-z]{3,9})[-/.,' ]*(\d{4}|\d{2})(?!\d)/i.exec(value);
  if (match) return isoDate(match[3], months.indexOf(match[2].slice(0, 3).toLowerCase()) + 1, match[1]);
  match = /^([a-z]{3,9})[-. ]+(\d{1,2})(?:st|nd|rd|th)?,? +(\d{4})(?!\d)/i.exec(value);
  if (match) return isoDate(match[3], months.indexOf(match[1].slice(0, 3).toLowerCase()) + 1, match[2]);
  match = /^(\d{4})(\d{2})(\d{2})(?!\d)/.exec(value);
  return match ? isoDate(match[1], Number(match[2]), match[3]) : null;
}

interface Amount {
  /** Without a sign. */
  value: string;
  side: EntryType | null;
}

export function parseAmount(text: string): Amount | null {
  const letters = text.toUpperCase();
  const side = /\bCR\b|\dCR\b/.test(letters) ? "INCOME" : /\bDR\b|\dDR\b/.test(letters) ? "EXPENSE" : null;
  const negative = /^\s*[^\d]*[-−(]/.test(text) || /\d\s*-\s*$/.test(text);
  let digits = text.replace(/[^\d.,]/g, "").replace(/^[.,]+(?=\d*[.,])/, "").replace(/[.,]+$/, "");
  // "GH₵1.234,50" uses the comma for the pesewas. "1,234" does not.
  if (/^\d{1,3}(\.\d{3})*,\d{1,2}$/.test(digits)) digits = digits.replaceAll(".", "").replace(",", ".");
  else digits = digits.replaceAll(",", "");
  if (digits.startsWith(".")) digits = `0${digits}`;
  if (!/^\d{1,16}(\.\d{1,8})?$/.test(digits)) return null;
  return { value: digits, side: side ?? (negative ? "EXPENSE" : null) };
}

const incomingWords = /\breceived\b|\bcash ?in\b|\bdeposit|\bcredit|\brefund|\binterest\b|\breversal\b|\bsalary\b|\binward\b/i;
const outgoingWords = /\bsent\b|\bpayment|\bpaid\b|\bcash ?out\b|\bdebit|\bwithdraw|\bairtime\b|\bpurchase|\bcharge|\bfee\b|\blevy\b|\btransfer to\b|\boutward\b|\bbill\b/i;

const isZero = (value: string) => !/[1-9]/.test(value);

/** Rows without a date are headings, totals and notes, and are passed over. */
export function readLines(rows: Table, columns: Columns, order?: DateOrder): ReadStatement {
  const cell = (row: string[], role: Role) => {
    const index = columns[role];
    return index === undefined ? "" : (row[index] ?? "").trim();
  };
  const numeric = rows.map((row) => /^(\d{1,2})[-/. ](\d{1,2})[-/. ]\d{2,4}/.exec(cell(row, "date"))).filter((match) => match !== null);
  const dayFirst = numeric.some((match) => Number(match[1]) > 12);
  const monthFirst = numeric.some((match) => Number(match[2]) > 12);
  const dateOrder = order ?? (monthFirst && !dayFirst ? "mdy" : "dmy");
  const dated = rows
    .map((row) => ({ row, occurredOn: parseDate(cell(row, "date"), dateOrder), balance: signed(cell(row, "balance")) }))
    .filter((item): item is typeof item & { occurredOn: string } => item.occurredOn !== null);

  // With minus signs in the amount column, a plain amount is money in.
  const usesSigns = columns.amount !== undefined
    && dated.some(({ row }) => parseAmount(cell(row, "amount"))?.side === "EXPENSE");
  const newestFirst = dated.length > 1 && dated[0].occurredOn > dated[dated.length - 1].occurredOn;
  const seen = new Map<string, number>();
  const lines: StatementLine[] = [];
  let leftOut = 0;

  dated.forEach(({ row, occurredOn, balance }, index) => {
    const older = dated[newestFirst ? index + 1 : index - 1]?.balance ?? null;
    const movement = movementOf(row, balance, older);
    if (!movement) {
      leftOut++;
      return;
    }
    if (isZero(movement.value)) return;
    const type = movement.side ?? "EXPENSE";
    const printed = `${occurredOn}|${row.map((value) => value.replace(/\s+/g, " ").trim()).join("|")}`.slice(0, 950);
    const repeats = seen.get(printed) ?? 0;
    seen.set(printed, repeats + 1);
    lines.push({
      occurredOn,
      type,
      amount: movement.value,
      description: describe(row, type),
      sure: movement.side !== null,
      source: `${printed}#${repeats}`,
    });
  });

  function movementOf(row: string[], balance: string | null, older: string | null): Amount | null {
    const before = signed(cell(row, "balanceBefore"));
    if (before !== null && balance !== null) {
      // The difference also covers fees and levies printed in columns of their own.
      const change = subtractMoney(balance, before);
      return { value: change.replace("-", "").replace(/\.?0+$/, "") || "0", side: change.startsWith("-") ? "EXPENSE" : "INCOME" };
    }
    const received = parseAmount(cell(row, "in"));
    const spent = parseAmount(cell(row, "out"));
    if (received && !isZero(received.value)) return { value: received.value, side: "INCOME" };
    if (spent && !isZero(spent.value)) return { value: spent.value, side: "EXPENSE" };
    const amount = parseAmount(cell(row, "amount"));
    if (!amount) return received ?? spent;
    const side = cell(row, "side").toUpperCase();
    if (/^(C|CR|CREDIT|IN|\+)$/.test(side)) return { value: amount.value, side: "INCOME" };
    if (/^(D|DR|DEBIT|OUT|-)$/.test(side)) return { value: amount.value, side: "EXPENSE" };
    if (amount.side) return amount;
    if (usesSigns) return { value: amount.value, side: "INCOME" };
    if (balance !== null && older !== null) {
      const change = subtractMoney(balance, older);
      if (isZero(subtractMoney(change, amount.value))) return { value: amount.value, side: "INCOME" };
      if (isZero(subtractMoney(change, `-${amount.value}`))) return { value: amount.value, side: "EXPENSE" };
    }
    const words = `${cell(row, "type")} ${cell(row, "description")}`;
    const incoming = incomingWords.test(words);
    const outgoing = outgoingWords.test(words);
    return { value: amount.value, side: incoming === outgoing ? null : incoming ? "INCOME" : "EXPENSE" };
  }

  function describe(row: string[], type: EntryType): string {
    const other = cell(row, type === "INCOME" ? "from" : "to");
    const text = cell(row, "description")
      || [cell(row, "type"), other, cell(row, "reference")].filter((part) => /[a-z0-9]/i.test(part)).join(" · ");
    return text.replace(/\s+/g, " ").slice(0, 500) || "Statement transaction";
  }

  const balances = dated.filter((item) => item.balance !== null);
  return {
    lines,
    leftOut,
    closingBalance: balances[newestFirst ? 0 : balances.length - 1]?.balance ?? null,
    unclearDates: numeric.length > 0 && !dayFirst && !monthFirst,
  };
}

function signed(text: string): string | null {
  const amount = parseAmount(text);
  if (!amount) return null;
  return amount.side === "EXPENSE" && !isZero(amount.value) ? `-${amount.value}` : amount.value;
}
