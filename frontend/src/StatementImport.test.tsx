import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { TransactionsPage } from "./components/TransactionsPage";
import { localDate } from "./utils/dates";
import { openStatement } from "./utils/statement";
import { learnFrom, suggestCategory } from "./utils/statement/categories";
import type { Transaction, TransactionCategory } from "./api/transactionApi";
import { findColumns, parseAmount, parseDate, readLines } from "./utils/statement/lines";
import { pdfTable, type PdfText } from "./utils/statement/pdf";
import { decodeText, parseCsv, type Table } from "./utils/statement/tables";

// Every browser can do this, but the test's stand-in for one cannot.
File.prototype.arrayBuffer ??= function readFile(this: File) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(reader.result as ArrayBuffer);
    reader.onerror = () => reject(reader.error);
    reader.readAsArrayBuffer(this);
  });
};

function read(table: Table) {
  const found = findColumns(table);
  if (!found) throw new Error("No headings were found");
  return readLines(table.slice(found.firstRow), found.columns);
}

const short = (table: Table) => read(table).lines.map((line) => `${line.occurredOn} ${line.type} ${line.amount} ${line.description}`);

describe("reading a statement", () => {
  it("reads a bank CSV with a heading block, quotes, thousands and separate money columns", () => {
    const statement = read(parseCsv([
      "Account name,Ama Mensah", "Opening balance,\"1,000.00\"", "",
      "Transaction Date,Value Date,Narration,Debit,Credit,Balance",
      "03/12/2026,04/12/2026,\"Shop, Osu \"\"main\"\"\",\"1,250.50\",,\"(250.50)\"",
      "14/12/2026,14/12/2026,Salary,0.00,\"5,000.00\",\"4,749.50\"",
      ",,Total,\"1,250.50\",\"5,000.00\",",
    ].join("\r\n")));
    expect(statement.lines.map(({ source: _source, ...line }) => line)).toEqual([
      { occurredOn: "2026-12-03", type: "EXPENSE", amount: "1250.50", description: "Shop, Osu \"main\"", sure: true },
      { occurredOn: "2026-12-14", type: "INCOME", amount: "5000.00", description: "Salary", sure: true },
    ]);
    expect(statement.closingBalance).toBe("4749.50");
    expect(statement.unclearDates).toBe(false);
  });

  it("works out direction and fees from the balances of a mobile money statement", () => {
    expect(short([
      ["TRANSACTION DATE", "FROM NAME", "TRANS. TYPE", "AMOUNT", "FEES", "E-LEVY", "BAL BEFORE", "BAL AFTER", "TO NAME", "REF"],
      ["01-Dec-2026 10:11:12 AM", "AMA MENSAH", "TRANSFER", "100", "0.75", "1", "500", "398.25", "KOFI ADDO", "Rent"],
      ["02-Dec-2026 09:00:00 AM", "YAW BOATENG", "TRANSFER", "50", "0", "0", "398.25", "448.25", "AMA MENSAH", "-"],
    ])).toEqual([
      "2026-12-01 EXPENSE 101.75 TRANSFER · KOFI ADDO · Rent",
      "2026-12-02 INCOME 50 TRANSFER · YAW BOATENG",
    ]);
  });

  it.each<[string, Table]>([
    ["minus signs", [["Date", "Description", "Amount"], ["2026-12-01", "A", "-5.00"], ["2026-12-02", "B", "7.00"]]],
    ["CR and DR", [["Date", "Description", "Amount"], ["2026-12-01", "A", "5.00DR"], ["2026-12-02", "B", "7.00 CR"]]],
    ["a DR/CR column", [["Date", "Description", "Amount", "DR/CR"], ["2026-12-01", "A", "5.00", "DR"], ["2026-12-02", "B", "7.00", "C"]]],
    ["a running balance", [["Date", "Description", "Amount", "Balance"], ["2026-11-30", "Start", "1.00", "10.00"], ["2026-12-01", "A", "5.00", "5.00"], ["2026-12-02", "B", "7.00", "12.00"]]],
  ])("tells money in from money out by %s", (_name, table) => {
    expect(short(table).slice(-2)).toEqual(["2026-12-01 EXPENSE 5.00 A", "2026-12-02 INCOME 7.00 B"]);
  });

  it("says when it is not sure, and counts lines without an amount", () => {
    const statement = read([["Date", "Details", "Amount"], ["01/02/2026", "Kwame", "5"], ["02/02/2026", "Note", ""], ["03/02/2026", "Cash in", "8"]]);
    expect(statement.lines.map((line) => [line.type, line.sure])).toEqual([["EXPENSE", false], ["INCOME", true]]);
    expect(statement.leftOut).toBe(1);
    expect(statement.unclearDates).toBe(true);
  });

  it("gives identical lines their own identity, the same way every time", () => {
    const table = [["Date", "Details", "Debit"], ["2026-02-01", "Bus", "5"], ["2026-02-01", "Bus", "5"]];
    const sources = read(table).lines.map((line) => line.source);
    expect(new Set(sources).size).toBe(2);
    expect(read(table).lines.map((line) => line.source)).toEqual(sources);
  });

  it("reads the date and amount styles banks use", () => {
    expect(["2026-12-01T10:00", "1/12/26", "01.12.2026 10:11", "1 December 2026", "01-DEC-26", "Dec 1, 2026", "20261201"].map((text) => parseDate(text)))
      .toEqual(Array(7).fill("2026-12-01"));
    expect(["31/02/2026", "12345", "Total", "01-Foo-2026"].map((text) => parseDate(text))).toEqual([null, null, null, null]);
    expect(parseDate("12/01/2026", "mdy")).toBe("2026-12-01");
    expect(["GHS 1,234.50", "GH₵ .50", "1.234,50", "1,234", "(20.00)", "20.00-", "-GHS 5"].map((text) => parseAmount(text)))
      .toEqual([
        { value: "1234.50", side: null }, { value: "0.50", side: null }, { value: "1234.50", side: null },
        { value: "1234", side: null }, { value: "20.00", side: "EXPENSE" }, { value: "20.00", side: "EXPENSE" },
        { value: "5", side: "EXPENSE" },
      ]);
    expect(["", "-", "n/a"].map((text) => parseAmount(text))).toEqual([null, null, null]);
  });

  it("decodes older text files", () => {
    expect(decodeText(new Uint8Array([0x43, 0x61, 0x66, 0xe9]))).toBe("Café");
    expect(decodeText(new Uint8Array([0xff, 0xfe, 0x41, 0x00]))).toBe("A");
  });

  it("rebuilds a PDF table with stacked headings, wrapped text and page footers", () => {
    const item = (text: string, x: number, y: number, width = text.length * 5): PdfText => ({ text, x, y, width, height: 10 });
    const table = pdfTable([
      item("Statement of account", 40, 20),
      item("Date", 40, 60), item("Narration", 120, 60), item("Money", 300, 60), item("Money", 380, 60), item("Balance", 460, 60),
      item("out", 305, 71), item("in", 385, 71),
      item("01 Dec 2026", 40, 90), item("Transfer to a very long shop", 120, 90), item("12.50", 303, 90), item("87.50", 465, 90),
      item("name in Accra", 120, 101),
      item("02 Dec 2026", 40, 120), item("Deposit", 120, 120), item("1,000.00", 370, 120), item("1,087.50", 455, 120),
      item("Page 1 of 1", 250, 800),
    ]);
    expect(short(table)).toEqual([
      "2026-12-01 EXPENSE 12.50 Transfer to a very long shop name in Accra",
      "2026-12-02 INCOME 1000.00 Deposit",
    ]);
    expect(read(table).closingBalance).toBe("1087.50");
  });

  it("keeps wrapped text with its own transaction when rows are centred", () => {
    const item = (text: string, x: number, y: number): PdfText => ({ text, x, y, width: text.length * 5, height: 10 });
    const table = pdfTable([
      item("Date", 40, 60), item("Narration", 120, 60), item("Debit", 300, 60),
      item("01 Dec 2026", 40, 90), item("Bus", 120, 90), item("5.00", 300, 90),
      item("Market shopping", 120, 114), item("02 Dec 2026", 40, 120), item("7.00", 300, 120), item("for the week", 120, 126),
      item("A gift", 120, 150), item("for", 120, 162), item("03 Dec 2026", 40, 162), item("9.00", 300, 162), item("Ama", 120, 174),
      item("04 Dec 2026", 40, 200), item("Fuel", 120, 200), item("8.00", 300, 200),
    ]);
    expect(short(table)).toEqual([
      "2026-12-01 EXPENSE 5.00 Bus", "2026-12-02 EXPENSE 7.00 Market shopping for the week",
      "2026-12-03 EXPENSE 9.00 A gift for Ama", "2026-12-04 EXPENSE 8.00 Fuel",
    ]);
  });

  it("opens an Excel workbook, and a web page saved as Excel", async () => {
    const sheet = (rows: string) => `<worksheet><sheetData>${rows}</sheetData></worksheet>`;
    const workbook = zip({
      "xl/sharedStrings.xml": "<sst><si><t>Date</t></si><si><t>Details</t></si><si><r><t>Mon</t></r><r><t>ey out</t></r></si></sst>",
      "xl/styles.xml": "<styleSheet><numFmts><numFmt numFmtId=\"170\" formatCode=\"dd\\-mmm\\-yyyy\"/></numFmts><cellXfs><xf numFmtId=\"0\"/><xf numFmtId=\"170\"/></cellXfs></styleSheet>",
      "xl/worksheets/sheet1.xml": sheet("<row><c r=\"A1\" t=\"inlineStr\"><is><t>Cover page</t></is></c></row>"),
      "xl/worksheets/sheet2.xml": sheet("<row><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c><c r=\"D1\" t=\"s\"><v>2</v></c></row>"
        + "<row><c r=\"A2\" s=\"1\"><v>46357.5</v></c><c r=\"B2\" t=\"inlineStr\"><is><t>Fuel</t></is></c><c r=\"D2\"><v>20.300000000000001</v></c></row>"),
    });
    const opened = await openStatement(new File([workbook], "statement.xlsx"));
    expect(readLines(opened.rows, opened.columns!).lines[0]).toMatchObject({
      occurredOn: "2026-12-01", description: "Fuel", amount: "20.3", type: "EXPENSE",
    });
    const page = await openStatement(new File(["<html><table><tr><th>Date</th><th>Credit</th></tr><tr><td>1/12/2026</td><td>5.00</td></tr></table>"], "s.xls"));
    expect(readLines(page.rows, page.columns!).lines).toHaveLength(1);
  });

  it("explains files it cannot read", async () => {
    const open = (...bytes: number[]) => openStatement(new File([new Uint8Array(bytes)], "file"));
    await expect(open(0xd0, 0xcf, 0x11, 0xe0)).rejects.toThrow("old or locked Excel file");
    await expect(open(0x50, 0x4b, 3, 4)).rejects.toThrow("damaged or locked");
    await expect(open(1, 0, 2)).rejects.toThrow("PDF, Excel or CSV");
    await expect(open()).rejects.toThrow("nothing to read");
  });
});

/** Stores files without compressing them, which a workbook may also do. */
function zip(files: Record<string, string>): Uint8Array<ArrayBuffer> {
  const parts: number[] = [];
  const directory: number[] = [];
  const number = (value: number, size: number) => Array.from({ length: size }, (_, index) => (value >>> (8 * index)) & 255);
  for (const [name, text] of Object.entries(files)) {
    const data = [...new TextEncoder().encode(text)];
    const title = [...new TextEncoder().encode(name)];
    const sizes = [...number(data.length, 4), ...number(data.length, 4), ...number(title.length, 2), 0, 0];
    directory.push(...number(0x02014b50, 4), ...Array(16).fill(0), ...sizes, ...Array(10).fill(0), ...number(parts.length, 4), ...title);
    parts.push(...number(0x04034b50, 4), ...Array(14).fill(0), ...sizes, ...title, ...data);
  }
  const count = number(Object.keys(files).length, 2);
  return new Uint8Array([
    ...parts, ...directory, ...number(0x06054b50, 4), 0, 0, 0, 0, ...count, ...count,
    ...number(directory.length, 4), ...number(parts.length, 4), 0, 0,
  ]);
}

describe("suggesting a category", () => {
  const food: TransactionCategory = { id: "food", name: "Groceries", kind: "EXPENSE" };
  const gym: TransactionCategory = { id: "gym", name: "Gym", kind: "EXPENSE" };
  const past = (description: string, categoryId: string | null, changes: Partial<Transaction> = {}) => ({
    type: "EXPENSE", description, categoryId, reversedByTransactionId: null, ...changes,
  } as Transaction);
  const suggest = (description: string, categories: TransactionCategory[] = [], items: Transaction[] = []) =>
    suggestCategory("EXPENSE", description, categories, learnFrom(items));

  it.each([
    ["BOLT.EU/O/2612 ACCRA", "new:Transport"], ["Bolt Food order", "new:Food"], ["MTN DATA BUNDLE 5GB", "new:Airtime and data"],
    ["School fees term 2", "new:School"], ["Transfer fee", "new:Bank fees"], ["E-LEVY", "new:Bank fees"],
    ["ECG prepaid", "new:Bills"], ["TRANSFER · KOFI ADDO · Rent", "new:Rent"],
    ["TRANSFER · KOFI ADDO", null], ["Current account", null], ["Boltman Ventures", null], ["1234 / 55", null],
  ])("reads %s", (description, expected) => expect(suggest(description)).toBe(expected));

  it("keeps money in and money out apart", () => {
    expect(suggestCategory("INCOME", "December salary", [], new Map())).toBe("new:Salary");
    expect(suggestCategory("INCOME", "Bolt refund", [food], new Map())).toBeNull();
    expect(suggest("December salary")).toBeNull();
  });

  it("prefers what the person has and did before", () => {
    expect(suggest("Shoprite Osu", [food])).toBe("food");
    expect(suggest("Osu gym, monthly", [food, gym])).toBe("gym");
    expect(suggest("KOFI ADDO 778", [gym], [past("Kofi Addo 123", "gym")])).toBe("gym");
    expect(suggest("Shoprite 9", [food, gym], [past("Shoprite 1", "gym")])).toBe("gym");
  });

  it("learns nothing from mixed, reversed or removed answers", () => {
    expect(suggest("Kofi", [food, gym], [past("Kofi", "gym"), past("Kofi", "food"), past("Kofi", "gym")])).toBeNull();
    expect(suggest("Kofi", [gym], [past("Kofi", "gym", { reversedByTransactionId: "r" })])).toBeNull();
    expect(suggest("Kofi", [], [past("Kofi", "gym")])).toBeNull();
  });
});

describe("importing a statement", () => {
  const account = {
    id: "account-1", name: "Primary bank", type: "BANK", accountClass: "ASSET", providerName: null, accountNumberLast4: null,
    currency: "GHS", currentBalance: 100, status: "ACTIVE", includeInTracking: true,
    createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00",
  };
  let statuses: string[];
  let saved: () => Response;
  let made: (name: string) => Response;
  let categories: unknown[];
  let sent: { path: string; body: Record<string, unknown> }[];
  const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

  beforeEach(() => {
    sent = [];
    statuses = ["NEW", "IMPORTED", "POSSIBLE_DUPLICATE", "NEW"];
    saved = () => json({ imported: 1, skipped: 0, balance: "80" });
    made = (name) => json({ id: `made-${name}`, name, kind: "EXPENSE" }, 201);
    categories = [{ id: "food", name: "Food", kind: "EXPENSE" }, { id: "pay", name: "Pay", kind: "INCOME" }];
    vi.stubGlobal("fetch", vi.fn(async (input: string, init: RequestInit = {}) => {
      const path = new URL(input, "http://localhost").pathname;
      if (init.method === "POST") sent.push({ path, body: JSON.parse(String(init.body)) as Record<string, unknown> });
      switch (path) {
        case "/api/v1/auth/csrf": return json({ headerName: "X", token: "t" });
        case "/api/v1/accounts": return json([account]);
        case "/api/v1/transaction-categories": return init.method === "POST"
          ? made((JSON.parse(String(init.body)) as { name: string }).name) : json(categories);
        case "/api/v1/transactions": return json({ items: [], page: 0, size: 25, totalItems: 0 });
        case "/api/v1/statement-imports/check": return json({ statuses });
        case "/api/v1/statement-imports": return saved();
        default: throw new Error(`Unexpected request: ${path}`);
      }
    }));
  });

  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
  });

  async function choose(text: string) {
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);
    fireEvent.click(await screen.findByRole("button", { name: "Import statement" }));
    fireEvent.change(screen.getByLabelText("Statement file"), { target: { files: [new File([text], "december.csv")] } });
    fireEvent.click(screen.getByRole("button", { name: "Read statement" }));
  }

  const csv = [
    "Date,Details,Debit,Credit", "2026-11-02,Market,20,", "2026-11-03,Old line,5,", "2026-11-04,Lunch,7.5,",
    `${localDate(3)},Later,,9`,
  ].join("\n");

  it("shows every line first, and saves only what is ticked", async () => {
    await choose(csv);
    const list = within(await screen.findByRole("list", { name: "Transactions in this statement" }));
    expect(list.getAllByRole("checkbox").map((box) => (box as HTMLInputElement).checked)).toEqual([true, false, false, false]);
    expect((list.getByRole("checkbox", { name: /Old line/ }) as HTMLInputElement).disabled).toBe(true);
    expect(list.getByText("May be recorded already")).toBeTruthy();
    expect(list.getByText("Future date")).toBeTruthy();
    expect(screen.getByText("Found 4 transactions. Nothing is saved yet.")).toBeTruthy();
    expect(sent.filter((request) => request.path === "/api/v1/statement-imports")).toHaveLength(0);

    fireEvent.change(list.getByLabelText(/Category of Market/), { target: { value: "food" } });
    fireEvent.change(list.getByLabelText("Description of 2 Nov 2026, GHS 20.00"), { target: { value: "Makola market" } });
    expect(screen.getByText("It becomes GHS 80.00")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Save 1 transaction" }));

    expect(await screen.findByText("1 transaction saved. Primary bank is now GHS 80.00.")).toBeTruthy();
    expect(sent.at(-1)?.body).toEqual({
      accountId: "account-1", currency: "GHS", keepBalance: false,
      lines: [{
        type: "EXPENSE", amount: "20", occurredOn: "2026-11-02", source: "2026-11-02|2026-11-02|Market|20|#0",
        categoryId: "food", description: "Makola market",
      }],
    });
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  describe("deleting one", () => {
    const wallet = {
      id: "import-1", accountId: "account-1", accountName: "Primary bank", accountRemoved: false, currency: "GHS", importedOn: "2026-12-29",
      count: 23, from: "2026-11-01", to: "2026-11-30", balance: "80", balanceAfterRemoval: "100",
    };
    let imports: (typeof wallet)[];
    let deleted: string[];
    let answer: () => Response;

    beforeEach(() => {
      imports = [wallet, { ...wallet, id: "import-2", count: 1, to: "2026-11-01", balanceAfterRemoval: "80" }];
      deleted = [];
      answer = () => json({ removed: 23, balance: "100" });
      const others = fetch;
      vi.stubGlobal("fetch", vi.fn(async (input: string, init: RequestInit = {}) => {
        const path = new URL(input, "http://localhost").pathname;
        if (init.method === "DELETE") {
          deleted.push(path);
          return answer();
        }
        return path === "/api/v1/statement-imports" && init.method !== "POST" ? json(imports) : others(input, init);
      }));
    });

    it("says what happens to the balance, and deletes only the chosen one", async () => {
      render(<TransactionsPage onOpenAccounts={vi.fn()} />);
      fireEvent.click(await screen.findByRole("button", { name: "Delete a statement" }));
      const dialog = within(screen.getByRole("dialog", { name: "Delete an imported statement" }));
      fireEvent.click(dialog.getByRole("button", { name: "Delete statement" }));
      expect(dialog.getByRole("alert").textContent).toBe("Choose the statement to delete.");
      expect(deleted).toEqual([]);

      fireEvent.click(dialog.getByRole("radio", { name: /1 transaction1 Nov 2026/ }));
      expect(dialog.getByText("Your Primary bank balance stays GHS 80.00.")).toBeTruthy();
      fireEvent.click(dialog.getByRole("radio", { name: /23 transactions/ }));
      expect(dialog.getByText("Your Primary bank balance goes from GHS 80.00 to GHS 100.00.")).toBeTruthy();

      answer = () => json({ detail: "Try later." }, 503);
      fireEvent.click(dialog.getByRole("button", { name: "Delete statement" }));
      expect(await dialog.findByText("Try later.")).toBeTruthy();

      answer = () => json({ removed: 23, balance: "100" });
      imports = [];
      fireEvent.click(dialog.getByRole("button", { name: "Delete statement" }));
      expect(await screen.findByText("Statement deleted. 23 transactions removed. Primary bank is now GHS 100.00.")).toBeTruthy();
      expect(deleted).toEqual(Array(2).fill("/api/v1/statement-imports/import-1"));
      expect(screen.queryByRole("dialog")).toBeNull();
      await waitFor(() => expect(screen.queryByRole("button", { name: "Delete a statement" })).toBeNull());
    });

    it("offers a statement whose account was removed, and says so", async () => {
      imports = [{ ...wallet, accountRemoved: true }];
      render(<TransactionsPage onOpenAccounts={vi.fn()} />);
      fireEvent.click(await screen.findByRole("button", { name: "Delete a statement" }));
      expect(screen.getByText("Imported on 29 Dec 2026, account removed")).toBeTruthy();
      fireEvent.click(screen.getByRole("button", { name: "Delete statement" }));
      expect(await screen.findByText(/^Statement deleted\. 23 transactions removed\./)).toBeTruthy();
      expect(deleted).toEqual(["/api/v1/statement-imports/import-1"]);
    });

    it("shows no button without an import, and closes without deleting", async () => {
      imports = [];
      const page = render(<TransactionsPage onOpenAccounts={vi.fn()} />);
      await screen.findByRole("button", { name: "Import statement" });
      expect(screen.queryByRole("button", { name: "Delete a statement" })).toBeNull();
      page.unmount();

      imports = [wallet];
      render(<TransactionsPage onOpenAccounts={vi.fn()} />);
      fireEvent.click(await screen.findByRole("button", { name: "Delete a statement" }));
      expect(screen.getByRole<HTMLInputElement>("radio").checked).toBe(true);
      fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(deleted).toEqual([]);
    });
  });

  const rides = "Date,Details,Debit\n2026-11-02,Bolt ride,20\n2026-11-03,Uber trip,5\n2026-11-04,Netflix,7\n2026-11-05,Kofi,3";
  const importLines = () => (sent.filter((request) => request.path === "/api/v1/statement-imports").at(-1)?.body.lines as
    { categoryId: string | null }[]).map((line) => line.categoryId);
  const created = () => sent.filter((request) => request.path === "/api/v1/transaction-categories").map((request) => request.body);

  it("creates only the suggested categories that are kept, once each", async () => {
    statuses = ["NEW", "NEW", "NEW", "NEW"];
    categories = [];
    await choose(rides);
    expect(await screen.findByText("3 have a suggested category. Change any that is wrong.")).toBeTruthy();
    expect(screen.getByLabelText<HTMLSelectElement>(/Category of Bolt/).selectedOptions[0].text).toBe("Transport (new)");
    expect(created()).toEqual([]);
    fireEvent.change(screen.getByLabelText(/Category of Netflix/), { target: { value: "" } });
    expect(screen.getAllByText("Suggested")).toHaveLength(2);
    fireEvent.click(screen.getByRole("button", { name: "Save 4 transactions" }));
    await waitFor(() => expect(importLines()).toEqual(["made-Transport", "made-Transport", null, null]));
    expect(created()).toEqual([{ kind: "EXPENSE", name: "Transport" }]);
  });

  it("does not create a category again when saving is tried again", async () => {
    statuses = ["NEW", "NEW", "IMPORTED", "NEW"];
    saved = () => json({ detail: "Try later." }, 503);
    await choose(rides);
    fireEvent.click(await screen.findByRole("button", { name: "Save 3 transactions" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Try later.");
    saved = () => json({ imported: 3, skipped: 0, balance: "72" });
    fireEvent.click(screen.getByRole("button", { name: "Save 3 transactions" }));
    expect(await screen.findByText(/3 transactions saved/)).toBeTruthy();
    expect(created()).toHaveLength(1);
    expect(importLines()).toEqual(["made-Transport", "made-Transport", null]);
  });

  it("uses a category that was added in another window", async () => {
    statuses = ["NEW", "NEW", "IMPORTED", "NEW"];
    await choose(rides);
    await screen.findByRole("button", { name: "Save 3 transactions" });
    made = () => json({ detail: "You already have a category with this name." }, 409);
    categories = [{ id: "theirs", name: "Transport", kind: "EXPENSE" }];
    fireEvent.click(screen.getByRole("button", { name: "Save 3 transactions" }));
    await waitFor(() => expect(importLines()).toEqual(["theirs", "theirs", null]));
  });

  it("keeps the balance when the lines are older than the account", async () => {
    await choose(csv.replaceAll("2026-11", "2025-11"));
    expect(((await screen.findByLabelText(/It already includes these/)) as HTMLInputElement).checked).toBe(true);
    expect(screen.getByText("It stays GHS 100.00")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Save 1 transaction" }));
    await waitFor(() => expect(sent.at(-1)?.body.keepBalance).toBe(true));
  });

  it("asks for the columns when it does not know the headings", async () => {
    statuses = ["NEW"];
    await choose("Dia,Que,Cuanto\n2026-11-02,Pan,-4");
    fireEvent.change(await screen.findByLabelText("Date"), { target: { value: "0" } });
    fireEvent.click(screen.getByRole("button", { name: "Read statement" }));
    expect(screen.getByRole("alert").textContent).toContain("Choose the date column");
    fireEvent.change(screen.getByLabelText("Description"), { target: { value: "1" } });
    fireEvent.change(screen.getByLabelText("Amount, in one column"), { target: { value: "2" } });
    fireEvent.click(screen.getByRole("button", { name: "Read statement" }));
    expect(await screen.findByText("−GHS 4.00")).toBeTruthy();
  });

  it("lets the person swap day and month when dates are unclear", async () => {
    statuses = ["NEW"];
    await choose("Date,Details,Debit\n02/03/2026,Bus,4");
    expect(await screen.findByText("2 Mar 2026")).toBeTruthy();
    fireEvent.click(screen.getByLabelText("Month first"));
    expect(await screen.findByText("3 Feb 2026")).toBeTruthy();
  });

  it("stays open with a clear message when reading or saving fails", async () => {
    await choose("hello");
    expect(await screen.findByText("Which column is which?")).toBeTruthy();
    cleanup();
    saved = () => json({ detail: "Activate this account before recording transactions on it." }, 409);
    await choose(csv);
    fireEvent.click(await screen.findByRole("button", { name: "Save 1 transaction" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Activate this account");
    expect(screen.getByRole("dialog")).toBeTruthy();
  });
});
