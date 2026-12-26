/** Reads spreadsheet files into rows of text, inside the browser. */
export type Table = string[][];

export class StatementError extends Error {}

const maxUnpackedBytes = 60_000_000;

export function decodeText(bytes: Uint8Array): string {
  if (bytes[0] === 0xff && bytes[1] === 0xfe) return new TextDecoder("utf-16le").decode(bytes);
  if (bytes[0] === 0xfe && bytes[1] === 0xff) return new TextDecoder("utf-16be").decode(bytes);
  try {
    return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  } catch {
    return new TextDecoder("windows-1252").decode(bytes);
  }
}

export function parseCsv(text: string): Table {
  const [best] = [",", ";", "\t", "|"]
    .map((delimiter) => {
      const rows = splitRows(text, delimiter);
      return { rows, cells: rows.reduce((total, row) => total + row.length - 1, 0) };
    })
    .sort((first, second) => second.cells - first.cells);
  return best.rows;
}

function splitRows(text: string, delimiter: string): Table {
  const rows: Table = [];
  let row: string[] = [];
  let cell = "";
  let quoted = false;
  const endRow = () => {
    row.push(cell.trim());
    if (row.some(Boolean)) rows.push(row);
    row = [];
    cell = "";
  };
  for (let index = 0; index < text.length; index++) {
    const character = text[index];
    if (quoted) {
      if (character !== '"') cell += character;
      else if (text[index + 1] === '"') cell += text[++index];
      else quoted = false;
    } else if (character === '"' && cell.trim() === "") {
      cell = "";
      quoted = true;
    } else if (character === delimiter) {
      row.push(cell.trim());
      cell = "";
    } else if (character === "\n" || character === "\r") {
      endRow();
    } else {
      cell += character;
    }
  }
  endRow();
  return rows;
}

/** Many banks offer an "Excel" download that is really a web page with a table in it. */
export function parseHtml(text: string): Table {
  const page = new DOMParser().parseFromString(text, "text/html");
  return [...page.querySelectorAll("tr")]
    .map((row) => [...row.querySelectorAll("th, td")].map((cell) => (cell.textContent ?? "").replace(/\s+/g, " ").trim()))
    .filter((row) => row.some(Boolean));
}

/** Returns one table for each sheet of an .xlsx workbook. */
export async function parseWorkbook(bytes: Uint8Array): Promise<Table[]> {
  const files = zipEntries(bytes);
  const budget = { left: maxUnpackedBytes };
  const read = async (name: string) => {
    const entry = files.get(name);
    if (!entry) return null;
    return new DOMParser().parseFromString(new TextDecoder().decode(await unpack(entry, budget)), "application/xml");
  };
  const strings = [...(await read("xl/sharedStrings.xml"))?.getElementsByTagName("si") ?? []].map(textOf);
  const dateStyles = readDateStyles(await read("xl/styles.xml"));
  const sheets = [...files.keys()]
    .filter((name) => /^xl\/worksheets\/[^/]+\.xml$/.test(name))
    .sort((first, second) => first.localeCompare(second, "en", { numeric: true }));
  if (sheets.length === 0) throw new StatementError("This spreadsheet could not be read. Save it as CSV and try again.");

  const tables: Table[] = [];
  for (const name of sheets) {
    const sheet = await read(name);
    tables.push([...sheet?.getElementsByTagName("row") ?? []].map((row) => {
      const cells: string[] = [];
      for (const cell of row.getElementsByTagName("c")) {
        const letters = /^[A-Z]+/.exec(cell.getAttribute("r") ?? "")?.[0];
        const column = letters
          ? [...letters].reduce((total, letter) => total * 26 + letter.charCodeAt(0) - 64, 0) - 1
          : cells.length;
        if (column < 200) cells[column] = cellText(cell, strings, dateStyles);
      }
      return Array.from(cells, (value) => value ?? "");
    }).filter((row) => row.some(Boolean)));
  }
  return tables;
}

function textOf(element: Element): string {
  return [...element.getElementsByTagName("t")].map((part) => part.textContent ?? "").join("").trim();
}

function cellText(cell: Element, strings: string[], dateStyles: Set<number>): string {
  const type = cell.getAttribute("t");
  if (type === "inlineStr") return textOf(cell);
  const value = cell.getElementsByTagName("v")[0]?.textContent ?? "";
  if (type === "s") return strings[Number(value)] ?? "";
  if (type || value === "" || !Number.isFinite(Number(value))) return value.trim();
  if (dateStyles.has(Number(cell.getAttribute("s") ?? "0"))) {
    return new Date(Date.UTC(1899, 11, 30) + Math.floor(Number(value)) * 86_400_000).toISOString().slice(0, 10);
  }
  // Spreadsheets keep 20.3 as 20.300000000000001.
  return String(Number(Number(value).toPrecision(15)));
}

function readDateStyles(styles: Document | null): Set<number> {
  const custom = new Set([...styles?.getElementsByTagName("numFmt") ?? []]
    .filter((format) => /[dy]/i.test((format.getAttribute("formatCode") ?? "").replace(/"[^"]*"|\[[^\]]*\]/g, "")))
    .map((format) => Number(format.getAttribute("numFmtId"))));
  const found = new Set<number>();
  [...styles?.getElementsByTagName("cellXfs")[0]?.getElementsByTagName("xf") ?? []].forEach((style, index) => {
    const format = Number(style.getAttribute("numFmtId"));
    if ((format >= 14 && format <= 17) || format === 22 || custom.has(format)) found.add(index);
  });
  return found;
}

interface ZipEntry {
  method: number;
  data: Uint8Array;
}

function zipEntries(bytes: Uint8Array): Map<string, ZipEntry> {
  const damaged = () => new StatementError("This spreadsheet is damaged or locked. Save it again and retry.");
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const entries = new Map<string, ZipEntry>();
  try {
    let end = bytes.length - 22;
    while (view.getUint32(end, true) !== 0x06054b50) end--;
    let position = view.getUint32(end + 16, true);
    for (let count = view.getUint16(end + 10, true); count > 0; count--) {
      if (view.getUint32(position, true) !== 0x02014b50) throw damaged();
      const size = view.getUint32(position + 20, true);
      const nameLength = view.getUint16(position + 28, true);
      const local = view.getUint32(position + 42, true);
      const start = local + 30 + view.getUint16(local + 26, true) + view.getUint16(local + 28, true);
      entries.set(new TextDecoder().decode(bytes.subarray(position + 46, position + 46 + nameLength)), {
        method: view.getUint16(position + 10, true),
        data: bytes.subarray(start, start + size),
      });
      position += 46 + nameLength + view.getUint16(position + 30, true) + view.getUint16(position + 32, true);
    }
  } catch {
    throw damaged();
  }
  return entries;
}

/** Stops early on a file that unpacks to far more than any statement holds. */
async function unpack(entry: ZipEntry, budget: { left: number }): Promise<Uint8Array> {
  if (entry.method === 0) return entry.data;
  const source = new ReadableStream<Uint8Array<ArrayBuffer>>({
    start(controller) {
      controller.enqueue(new Uint8Array(entry.data));
      controller.close();
    },
  });
  const reader = source.pipeThrough(new DecompressionStream("deflate-raw")).getReader();
  const parts: Uint8Array[] = [];
  let length = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    budget.left -= value.length;
    if (budget.left < 0) throw new StatementError("This spreadsheet is too large.");
    parts.push(value);
    length += value.length;
  }
  const whole = new Uint8Array(length);
  let offset = 0;
  for (const part of parts) {
    whole.set(part, offset);
    offset += part.length;
  }
  return whole;
}
