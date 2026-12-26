import { columnsFrom, parseAmount, parseDate, type Columns } from "./lines";
import { StatementError, type Table } from "./tables";

/** A piece of text on a page. `y` grows downwards, across all pages. */
export interface PdfText {
  text: string;
  x: number;
  width: number;
  y: number;
  height: number;
}

interface Cell {
  text: string;
  start: number;
  end: number;
}

const maxPages = 60;

export async function readPdf(bytes: Uint8Array): Promise<Table> {
  // Loaded only for a PDF, because it is far larger than the rest of the app.
  const [pdf, worker] = await Promise.all([
    import("pdfjs-dist/legacy/build/pdf.mjs"),
    import("pdfjs-dist/legacy/build/pdf.worker.min.mjs?url"),
  ]);
  pdf.GlobalWorkerOptions.workerSrc = worker.default;
  const task = pdf.getDocument({ data: bytes, useWasm: false, verbosity: 0 });
  try {
    const document = await task.promise;
    if (document.numPages > maxPages) {
      throw new StatementError(`This PDF has more than ${maxPages} pages. Download a shorter period.`);
    }
    const texts: PdfText[] = [];
    let top = 0;
    for (let number = 1; number <= document.numPages; number++) {
      const page = await document.getPage(number);
      const view = page.getViewport({ scale: 1 });
      for (const item of (await page.getTextContent()).items) {
        if (!("str" in item) || !item.str.trim()) continue;
        const [x, y] = view.convertToViewportPoint(item.transform[4], item.transform[5]);
        const height = item.height || Math.hypot(item.transform[2], item.transform[3]);
        texts.push({ text: item.str, x, width: item.width, y: top + y, height });
      }
      top += view.height + 1000;
    }
    if (texts.length === 0) {
      throw new StatementError("This PDF is a picture of a statement, so its text cannot be read. Download it from your bank's app or website.");
    }
    return pdfTable(texts);
  } catch (error) {
    if (error instanceof StatementError) throw error;
    if (error instanceof Error && error.name === "PasswordException") {
      throw new StatementError("This PDF is locked with a password. Open it, save or print it as a new PDF without the password, then choose that one.");
    }
    throw new StatementError("This PDF could not be read. Download it again, or choose a CSV or Excel statement.");
  } finally {
    void task.destroy();
  }
}

/** Rebuilds the statement's table from where each piece of text is printed. */
export function pdfTable(texts: PdfText[]): Table {
  const lines = groupLines(texts);
  const header = findHeader(lines);
  if (!header) return lines.map((line) => joinCells(line).map((cell) => cell.text));

  const { cells, columns, next } = header;
  const names = cells.map((cell) => cell.text);
  const rows: Table = [names];
  const body = lines.slice(next).map((line) => {
    const row = cells.map(() => "");
    for (const item of line) {
      const index = columnFor(item, cells);
      row[index] = `${row[index]} ${item.text}`.trim();
    }
    return { row, y: line[0].y, height: line[0].height };
  }).filter(({ row }) => row.some((value, index) => value && !names[index].includes(value)));

  // Long text is printed on several lines, below the date or centred around it. Each extra line goes with
  // whichever neighbour is closer, because banks leave more room between transactions than inside one.
  let current: string[] | null = null;
  let waiting: string[][] = [];
  body.forEach(({ row, y, height }, index) => {
    const above = index > 0 ? y - body[index - 1].y : Infinity;
    const below = index + 1 < body.length ? body[index + 1].y - y : Infinity;
    if (parseDate(row[columns.date!])) {
      current = above < height * 2.2 ? joinRows([...waiting, row]) : row;
      waiting = [];
      rows.push(current);
    } else if (/^(page|total|closing|opening)\b/i.test(row.find(Boolean) ?? "")) {
      current = null;
      waiting = [];
    } else if (below + 1 < above) {
      waiting = above < height * 2.2 ? [...waiting, row] : [row];
      current = null;
    } else if (above < height * 2.2 && waiting.length > 0) {
      waiting.push(row);
    } else if (above < height * 2.2 && current) {
      current = joinRows([current, row]);
      rows[rows.length - 1] = current;
    } else {
      current = null;
    }
  });
  return rows;
}

function joinRows(parts: string[][]): string[] {
  return parts[0].map((_, index) => parts.map((part) => part[index]).filter(Boolean).join(" "));
}

function groupLines(texts: PdfText[]): PdfText[][] {
  const lines: PdfText[][] = [];
  for (const item of [...texts].sort((first, second) => first.y - second.y)) {
    const line = lines[lines.length - 1];
    if (line && item.y - line[0].y < Math.max(2, item.height * .4)) line.push(item);
    else lines.push([item]);
  }
  return lines.map((line) => line.sort((first, second) => first.x - second.x));
}

function joinCells(line: PdfText[]): Cell[] {
  const cells: Cell[] = [];
  for (const item of line) {
    const cell = cells[cells.length - 1];
    const end = item.x + item.width;
    if (cell && item.x - cell.end < item.height * .5) {
      cell.text += item.x - cell.end > item.height * .1 ? ` ${item.text}` : item.text;
      cell.end = Math.max(cell.end, end);
    } else {
      cells.push({ text: item.text.trim(), start: item.x, end });
    }
  }
  return cells;
}

/** Headings can take up to three lines, such as "Balance" above "before". */
function findHeader(lines: PdfText[][]): { cells: Cell[]; columns: Columns; next: number } | null {
  let best: { cells: Cell[]; columns: Columns; next: number } | null = null;
  for (let first = 0; first < Math.min(lines.length, 120); first++) {
    for (let count = 1; count <= 3 && first + count <= lines.length; count++) {
      const group = lines.slice(first, first + count);
      if (count > 1 && group[count - 1][0].y - group[count - 2][0].y > group[0][0].height * 2) break;
      if (group.some((line) => line.some((item) => parseDate(item.text) || /\d[.,]\d{2}\b/.test(item.text)))) break;
      const cells = stack(group.map(joinCells));
      const columns = columnsFrom(cells.map((cell) => cell.text));
      const score = (found: Columns) => Object.keys(found).length;
      if (columns && (!best || (first < best.next && score(columns) > score(best.columns)))) {
        best = { cells, columns, next: first + count };
      }
    }
    if (best && first >= best.next) break;
  }
  return best;
}

function stack(lines: Cell[][]): Cell[] {
  const cells: Cell[] = [];
  for (const cell of lines.flat()) {
    const above = cells.find((other) => cell.start < other.end && cell.end > other.start);
    if (above) {
      above.text += ` ${cell.text}`;
      above.start = Math.min(above.start, cell.start);
      above.end = Math.max(above.end, cell.end);
    } else {
      cells.push({ ...cell });
    }
  }
  return cells.sort((first, second) => first.start - second.start);
}

function columnFor(item: PdfText, cells: Cell[]): number {
  const end = item.x + item.width;
  const overlaps = cells.map((cell) => Math.min(end, cell.end) - Math.max(item.x, cell.start));
  const closest = overlaps.indexOf(Math.max(...overlaps));
  if (overlaps[closest] > 0 || /^[^a-z]*\d[.,]\d{2}\D*$/i.test(item.text) && parseAmount(item.text)) return closest;
  // Text starts under its heading and can run on well past it.
  const left = cells.filter((cell) => cell.start <= item.x + 2).length - 1;
  return left === -1 ? 0 : left;
}
