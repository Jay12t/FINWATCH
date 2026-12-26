import { findColumns, type Columns } from "./lines";
import { decodeText, parseCsv, parseHtml, parseWorkbook, StatementError, type Table } from "./tables";

const maxFileBytes = 15_000_000;

export interface StatementTable {
  rows: Table;
  /** Null when the headings were not recognised, so the person has to point them out. */
  columns: Columns | null;
}

/** Opens the file on this device. Nothing is sent anywhere. */
export async function openStatement(file: File): Promise<StatementTable> {
  if (file.size > maxFileBytes) throw new StatementError("This file is larger than 15 MB. Download a shorter period.");
  const bytes = new Uint8Array(await file.arrayBuffer());
  const tables = (await readTables(bytes)).filter((table) => table.length > 0);
  if (tables.length === 0) throw new StatementError("There is nothing to read in this file.");
  for (const table of tables) {
    const found = findColumns(table);
    if (found) return { rows: table.slice(found.firstRow), columns: found.columns };
  }
  return { rows: tables.reduce((largest, table) => table.length > largest.length ? table : largest), columns: null };
}

async function readTables(bytes: Uint8Array): Promise<Table[]> {
  const start = String.fromCharCode(...bytes.subarray(0, 1024));
  if (start.includes("%PDF-")) return [await (await import("./pdf")).readPdf(bytes)];
  if (start.startsWith("PK")) return parseWorkbook(bytes);
  if (start.startsWith("\xD0\xCF\x11\xE0")) {
    throw new StatementError("This is an old or locked Excel file. Open it, save it as .xlsx or CSV, then choose that one.");
  }
  const text = decodeText(bytes);
  if (text.includes("\0")) throw new StatementError("Choose a statement in PDF, Excel or CSV format.");
  return [/^\s*</.test(text) ? parseHtml(text) : parseCsv(text)];
}
