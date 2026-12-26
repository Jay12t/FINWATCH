import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ReportsPage } from "./components/ReportsPage";
import { toCsv } from "./utils/csv";
import { monthRange, shiftMonth } from "./utils/periods";
import { monthlyReport, reportRows } from "./utils/report";

const summary = {
  currency: "GHS", balance: "0", income: "0", expenses: "0", netCashFlow: "0", saved: "0", step: "DAY" as const,
  candles: [], series: [{ from: "2026-02-01", to: "2026-02-28", income: "0", expenses: "0" }],
  spending: [] as { categoryId: string | null; categoryName: string | null; amount: string; percent: string }[],
  accounts: [] as { id: string; name: string; type: string; balance: string; percent: string | null }[],
};
const march = {
  ...summary, income: "2000", expenses: "500.10", netCashFlow: "1499.90", saved: "230",
  spending: [
    { categoryId: "food", categoryName: "Food", amount: "300.1", percent: "60" },
    { categoryId: null, categoryName: null, amount: "200", percent: "40" },
  ],
  accounts: [
    { id: "bank", name: "Main bank", type: "BANK", balance: "1234567890123456.12345678", percent: "100" },
    { id: "new", name: "New wallet", type: "BANK", balance: "50", percent: "0" },
  ],
};
const february = {
  ...summary, income: "1600", expenses: "700", netCashFlow: "900", saved: "80",
  spending: [
    { categoryId: "food", categoryName: "Food", amount: "400.2", percent: "57" },
    { categoryId: "rent", categoryName: "Rent", amount: "299.8", percent: "43" },
  ],
  accounts: [{ id: "bank", name: "Main bank", type: "BANK", balance: "1234567890123456.12345677", percent: "100" }],
};
const trend = {
  ...summary, income: "9000", expenses: "4000", step: "MONTH" as const,
  series: [
    { from: "2026-02-01", to: "2026-02-28", income: "1600", expenses: "700" },
    { from: "2026-03-01", to: "2026-03-31", income: "2000", expenses: "500.10" },
  ],
};
let respond: (from: string, to: string | null) => Response;
let ranges: string[];

function dashboard(currencies: unknown[], changes = {}) {
  return new Response(JSON.stringify({
    from: "2026-03-01", to: null, totalAccounts: 2, activeAccounts: 2, excludedAccounts: 0, activeGoals: 0,
    currencies, goals: [], ...changes,
  }));
}

function answers(from: string) {
  if (from === "2026-03-01") return dashboard([march]);
  if (from === "2026-02-01") return dashboard([february]);
  if (from === "2025-04-01") return dashboard([trend]);
  return dashboard([summary]);
}

beforeEach(() => {
  vi.useFakeTimers({ now: new Date(2026, 3, 10, 12), toFake: ["Date"] });
  ranges = [];
  respond = answers;
  vi.stubGlobal("fetch", vi.fn(async (input: string) => {
    const url = new URL(input, "http://localhost");
    if (url.pathname !== "/api/v1/dashboard") throw new Error(`Unexpected request: ${url.pathname}`);
    const from = url.searchParams.get("from") ?? "";
    const to = url.searchParams.get("to");
    ranges.push(`${from}..${to ?? "now"}`);
    return respond(from, to);
  }));
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

async function openMarch() {
  render(<ReportsPage onOpenAccounts={vi.fn()} />);
  await screen.findByRole("heading", { name: "April 2026" });
  ranges = [];
  fireEvent.change(screen.getByLabelText("Month"), { target: { value: "2026-03" } });
  await screen.findByRole("heading", { name: "March 2026" });
}

const stat = (label: string) => screen.getByText(label, { selector: "dt" }).parentElement?.textContent;
const rows = (table: string) => within(screen.getByRole("region", { name: table })).getAllByRole("row")
  .map((row) => [...row.children].map((cell) => cell.textContent));

describe("monthly reports", () => {
  it("opens on this month up to now and says it is not finished", async () => {
    render(<ReportsPage onOpenAccounts={vi.fn()} />);

    expect(screen.getByText("Loading your report…")).toBeTruthy();
    expect(await screen.findByText(/not finished, so it is compared with all of March 2026/)).toBeTruthy();
    expect(ranges).toEqual(["2026-04-01..now", "2026-03-01..2026-03-31", "2025-05-01..now"]);
  });

  it("asks for the whole chosen month, the one before and twelve months", async () => {
    await openMarch();
    expect(ranges).toEqual(["2026-03-01..2026-03-31", "2026-02-01..2026-02-28", "2025-04-01..2026-03-31"]);
    expect(screen.queryByText(/not finished/)).toBeNull();
  });

  it("compares each figure with the month before", async () => {
    await openMarch();
    expect(stat("Income")).toBe("IncomeGHS 2,000.00GHS 400.00 (25%) more than February 2026");
    expect(stat("Expenses")).toBe("ExpensesGHS 500.10GHS 199.90 (29%) less than February 2026");
    expect(stat("Net cash flow")).toBe("Net cash flowGHS 1,499.90You kept 75% of your income");
    expect(stat("Added to savings")).toContain("GHS 150.00");
    expect(screen.getByRole("group", { name: /Income and expenses over time/ })).toBeTruthy();
  });

  it("lists categories from both months and exact account balances", async () => {
    await openMarch();
    expect(rows("Spending by category")).toEqual([
      ["Category", "Mar 2026", "Feb 2026", "Change"],
      ["Food", "GHS 300.10", "GHS 400.20", "GHS −100.10"],
      ["No category", "GHS 200.00", "GHS 0.00", "+GHS 200.00"],
      ["Rent", "GHS 0.00", "GHS 299.80", "GHS −299.80"],
    ]);
    expect(rows("Account balances")).toEqual([
      ["Account", "Start", "End", "Change"],
      ["Main bank", "GHS 1,234,567,890,123,456.12345677", "GHS 1,234,567,890,123,456.12345678", "+GHS 0.00000001"],
      ["New wallet", "—", "GHS 50.00", "—"],
    ]);
  });

  it("keeps currencies apart", async () => {
    const dollars = { ...summary, currency: "USD", income: "70", netCashFlow: "70" };
    respond = (from) => dashboard(from === "2026-04-01" ? [march, dollars] : [february]);
    render(<ReportsPage onOpenAccounts={vi.fn()} />);
    fireEvent.change(await screen.findByLabelText("Currency"), { target: { value: "USD" } });

    expect(stat("Income")).toBe("IncomeUSD 70.00USD 70.00 more than March 2026");
    expect(document.querySelector(".overview-stats")?.textContent).not.toContain("GHS");
  });

  it("downloads exact figures and prints", async () => {
    await openMarch();
    let saved: Blob | undefined;
    vi.stubGlobal("URL", Object.assign(URL, {
      createObjectURL: (blob: Blob) => {
        saved = blob;
        return "blob:report";
      },
      revokeObjectURL: vi.fn(),
    }));
    const names: string[] = [];
    vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(function click(this: HTMLAnchorElement) {
      names.push(this.download);
    });
    const print = vi.fn();
    vi.stubGlobal("print", print);

    fireEvent.click(screen.getByRole("button", { name: "Download" }));
    fireEvent.click(screen.getByRole("button", { name: "Print" }));

    expect(names).toEqual(["finwatch-report-2026-03-GHS.csv"]);
    expect(saved?.type).toContain("text/csv");
    expect(print).toHaveBeenCalledOnce();
  });

  it("writes a spreadsheet that opens safely", () => {
    const csv = toCsv(reportRows(monthlyReport({
      ...march, spending: [{ categoryId: "x", categoryName: "=HYPERLINK(\"bad\")", amount: "5", percent: "100" }],
    }, february), "March 2026", false));

    expect(csv).toContain("Income,2000.00,1600.00,400.00");
    expect(csv).toContain("Expenses,500.10,700.00,-199.90");
    expect(csv).toContain("Added to savings goals,150.00");
    expect(csv).toContain("\"'=HYPERLINK(\"\"bad\"\")\",5.00,0.00,5.00,100");
    expect(csv).toContain("Main bank,1234567890123456.12345677,1234567890123456.12345678,0.00000001");
    expect(csv).toContain("New wallet,,50.00,");
    expect(toCsv([["@cmd", "-5", "-5+1", "a,b"]])).toBe("'@cmd,-5,'-5+1,\"a,b\"");
  });

  it("removes old figures while loading, and retries after a failure", async () => {
    await openMarch();
    respond = () => new Response("", { status: 500 });
    fireEvent.change(screen.getByLabelText("Month"), { target: { value: "2026-02" } });
    expect(screen.queryByText("GHS 2,000.00")).toBeNull();

    const retry = await screen.findByRole("button", { name: "Try again" });
    expect(screen.queryByRole("button", { name: "Download" })).toBeNull();
    respond = answers;
    fireEvent.click(retry);
    expect(await screen.findByRole("heading", { name: "February 2026" })).toBeTruthy();
    expect(stat("Income")).toContain("GHS 1,600.00");
  });

  it("guides new users and explains when every account is excluded", async () => {
    respond = () => dashboard([], { totalAccounts: 0 });
    render(<ReportsPage onOpenAccounts={vi.fn()} />);
    expect(await screen.findByText("Start with your first account")).toBeTruthy();
    cleanup();

    respond = () => dashboard([], { excludedAccounts: 2 });
    render(<ReportsPage onOpenAccounts={vi.fn()} />);
    expect(await screen.findByText("No tracked accounts")).toBeTruthy();
  });

  it("on a phone steps through months and tells the same exact story", async () => {
    vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    render(<ReportsPage onOpenAccounts={vi.fn()} />);
    await screen.findByText(/not finished/);
    expect(screen.getByRole<HTMLButtonElement>("button", { name: "Next month" }).disabled).toBe(true);
    expect(stat("Net cash flow so far")).toContain("Income less expenses");
    expect(stat("Income")).toBe("IncomeGHS 0.00100% less than all of Mar");
    fireEvent.click(screen.getByRole("button", { name: "Previous month" }));

    expect(await screen.findByText("You kept 75% of your income")).toBeTruthy();
    expect(screen.getByLabelText<HTMLSelectElement>("Month").value).toBe("2026-03");
    expect(stat("Income")).toBe("IncomeGHS 2,000.0025% more than Feb");
    expect(stat("Expenses")).toBe("ExpensesGHS 500.1029% less than Feb");
    expect(stat("Added to savings")).toBe("Added to savingsGHS 150.00");
    const items = (region: string) => within(within(screen.getByRole("region", { name: region })).getAllByRole("list")[0])
      .getAllByRole("listitem").map((item) => item.textContent);
    expect(items("Spending by category")).toEqual([
      "FoodGHS 300.1060% of expenses · GHS 100.10 less than Feb",
      "No categoryGHS 200.0040% of expenses · GHS 200.00 more than Feb",
      "RentGHS 0.00GHS 299.80 less than Feb",
    ]);
    expect(items("Account balances")).toEqual([
      "Main bankStarted at GHS 1,234,567,890,123,456.12345677GHS 1,234,567,890,123,456.12345678+GHS 0.00000001",
      "New walletNew this monthGHS 50.00",
    ]);
    expect(screen.getByRole("button", { name: "Download" })).toBeTruthy();

    fireEvent.change(screen.getByLabelText("Month"), { target: { value: "2024-05" } });
    expect(screen.getByRole<HTMLButtonElement>("button", { name: "Previous month" }).disabled).toBe(true);
  });

  it("works out months across years", () => {
    expect(shiftMonth("2026-01", -1)).toBe("2025-12");
    expect(monthRange("2024-02")).toEqual({ from: "2024-02-01", to: "2024-02-29" });
    expect(monthRange("2025-12")).toEqual({ from: "2025-12-01", to: "2025-12-31" });
    expect(monthRange("2026-04")).toEqual({ from: "2026-04-01" });
  });
});
