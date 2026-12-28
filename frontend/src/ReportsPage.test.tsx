import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Compared, CurrencyReport, Report } from "./api/reportApi";
import { ReportsPage } from "./components/ReportsPage";
import { toCsv } from "./utils/csv";
import { changeNote, reportRows } from "./utils/report";
import { datesProblem, periodName, periodStart, recentPeriods, spanName } from "./utils/reportPeriods";

const amount = (
  now: string, before: string | null = null, change: string | null = null, changePercent: string | null = null,
): Compared => ({ amount: now, before, change, changePercent });
const nothing = amount("0", "0", "0");
const still = {
  income: "0", expenses: "0", transfersIn: "0", transfersOut: "0", toSavings: "0", fromSavings: "0",
  startingBalance: "0", corrections: "0", reversed: "0",
};

const cedis: CurrencyReport = {
  currency: "GHS",
  compared: true,
  income: {
    total: amount("2000", "1600", "400", "25"),
    categories: [
      { id: "pay", name: "Salary", removed: false, amount: amount("2000", "1600", "400", "25"), percent: "100" },
    ],
    accounts: [
      { id: "bank", name: "Main bank", removed: false, amount: amount("2000", "1600", "400", "25"), percent: "100" },
    ],
  },
  expenses: {
    total: amount("500.1", "700", "-199.9", "-28.6"),
    categories: [
      { id: "food", name: "Food", removed: false, amount: amount("300.1", "400.2", "-100.1", "-25"), percent: "60" },
      { id: null, name: null, removed: false, amount: amount("200", "0", "200"), percent: "40" },
      { id: "rent", name: "Rent", removed: false, amount: amount("0", "299.8", "-299.8", "-100"), percent: "0" },
    ],
    accounts: [
      { id: "old", name: "Old wallet", removed: true, amount: amount("500.1", "700", "-199.9", "-28.6"), percent: "100" },
    ],
  },
  netCashFlow: amount("1499.9", "900", "599.9", "66.7"),
  keptPercent: "75",
  series: [
    { from: "2026-03-01", to: "2026-03-01", income: "2000", expenses: "0", net: "2000", contributed: "150", withdrawn: "0", saved: "230" },
    { from: "2026-03-02", to: "2026-03-02", income: "0", expenses: "500.1", net: "-500.1", contributed: "0", withdrawn: "20", saved: "210" },
  ],
  balances: {
    opening: "100",
    closing: "1234567890123456.12345678",
    accounts: [
      {
        id: "bank", name: "Main bank", removed: false, opening: "100", closing: "1234567890123456.12345678",
        movements: { ...still, income: "2000", transfersIn: "50", transfersOut: "-80", toSavings: "-150", fromSavings: "20" },
      },
      {
        id: "old", name: "Old wallet", removed: true, opening: "0", closing: "0",
        movements: { ...still, expenses: "-500.1", startingBalance: "500", corrections: "0.1" },
      },
    ],
  },
  savings: {
    opening: "80",
    contributed: amount("150", "0", "150"),
    withdrawn: amount("20", "0", "20"),
    closing: "210",
    goals: [{
      id: "goal", name: "Laptop", status: "ACTIVE", targetAmount: "840", opening: "80", contributed: "150",
      withdrawn: "20", closing: "210", percentComplete: "25",
    }],
  },
};
const empty = (currency: string): CurrencyReport => ({
  currency, compared: true, keptPercent: null, netCashFlow: nothing, series: cedis.series.map((point) => ({
    ...point, income: "0", expenses: "0", net: "0", contributed: "0", withdrawn: "0", saved: "0",
  })),
  income: { total: nothing, categories: [], accounts: [] },
  expenses: { total: nothing, categories: [], accounts: [] },
  balances: { opening: "0", closing: "0", accounts: [] },
  savings: { opening: "0", contributed: nothing, withdrawn: nothing, closing: "0", goals: [] },
});
const march: Report = {
  period: "MONTH", from: "2026-03-01", to: "2026-03-31", end: "2026-03-31", finished: true,
  comparedWith: { from: "2026-02-01", to: "2026-02-28" }, step: "DAY", currencies: [cedis],
};
const april: Report = {
  ...march, from: "2026-04-01", to: "2026-04-30", end: "2026-04-10", finished: false,
  comparedWith: { from: "2026-03-01", to: "2026-03-10" },
};

let respond: (query: URLSearchParams) => unknown;
let requests: string[];

function usePhone() {
  vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
}

beforeEach(() => {
  vi.useFakeTimers({ now: new Date(2026, 3, 10, 12), toFake: ["Date"] });
  requests = [];
  respond = (query) => query.get("date") === "2026-04-10" ? april : march;
  vi.stubGlobal("fetch", vi.fn(async (input: string) => {
    const url = new URL(input, "http://localhost");
    if (url.pathname !== "/api/v1/reports") throw new Error(`Unexpected request: ${url.pathname}`);
    requests.push(url.searchParams.toString());
    const answer = respond(url.searchParams);
    return answer instanceof Response ? answer : new Response(JSON.stringify(answer));
  }));
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

async function openMarch(view?: string) {
  render(<ReportsPage onOpenAccounts={vi.fn()} />);
  await screen.findByRole("heading", { name: "April 2026 so far" });
  requests = [];
  fireEvent.click(screen.getByRole("button", { name: "Earlier" }));
  await screen.findByRole("heading", { name: "March 2026" });
  if (view) fireEvent.click(screen.getByRole("button", { name: view }));
}

const choose = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const stat = (label: string) => screen.getByText(label, { selector: "dt" }).parentElement?.textContent;
const rows = (region: string) => within(within(screen.getByRole("region", { name: region })).getAllByRole("table").at(-1)!)
  .getAllByRole("row").map((row) => [...row.children].map((cell) => cell.textContent));

describe("reports", () => {
  it("opens on this month so far, with one request, and names the days it is compared with", async () => {
    render(<ReportsPage onOpenAccounts={vi.fn()} />);
    expect(screen.getByText("Loading your report…")).toBeTruthy();
    expect(await screen.findByRole("heading", { name: "April 2026 so far" })).toBeTruthy();
    expect(screen.getByText(/Compared with 1 to 10 Mar 2026\./)).toBeTruthy();
    expect(requests).toEqual(["period=MONTH&date=2026-04-10&compare=PREVIOUS"]);
    expect(screen.getByRole<HTMLButtonElement>("button", { name: "Later" }).disabled).toBe(true);
  });

  it("asks for the chosen period and comparison", async () => {
    await openMarch();
    expect(requests).toEqual(["period=MONTH&date=2026-03-01&compare=PREVIOUS"]);

    requests = [];
    for (const [period, date] of [["DAY", "2026-04-10"], ["WEEK", "2026-04-10"], ["QUARTER", "2026-04-10"], ["YEAR", "2026-04-10"]]) {
      choose("Period", period);
      await waitFor(() => expect(requests.at(-1)).toBe(`period=${period}&date=${date}&compare=PREVIOUS`));
    }
    choose("Dates", "2024-01-01");
    choose("Compare with", "YEAR_BEFORE");
    await waitFor(() => expect(requests.at(-1)).toBe("period=YEAR&date=2024-01-01&compare=YEAR_BEFORE"));
    choose("Period", "LAST_12_MONTHS");
    await waitFor(() => expect(requests.at(-1))
      .toBe("period=CUSTOM&from=2025-05-01&to=2026-04-10&step=MONTH&compare=YEAR_BEFORE"));
    expect(screen.queryByLabelText("Dates")).toBeNull();
  });

  it("asks for chosen dates only when both can be used", async () => {
    await openMarch();
    choose("Period", "CUSTOM");
    await waitFor(() => expect(requests.at(-1)).toBe("period=CUSTOM&from=2026-03-01&to=2026-04-10&compare=PREVIOUS"));
    const count = requests.length;

    choose("First day", "2026-04-20");
    expect(screen.getByRole("alert").textContent).toBe("The first date must not be after the last one.");
    choose("First day", "");
    expect(screen.getByRole("alert").textContent).toBe("Choose both dates.");
    expect(requests).toHaveLength(count);

    choose("First day", "2026-02-10");
    await waitFor(() => expect(requests.at(-1)).toContain("from=2026-02-10&to=2026-04-10"));
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("sums up the period with exact changes", async () => {
    await openMarch();
    expect(stat("Income")).toBe("IncomeGHS 2,000.00GHS 400.00 (25%) more than February 2026");
    expect(stat("Expenses")).toBe("ExpensesGHS 500.10GHS 199.90 (28.6%) less than February 2026");
    expect(stat("Net cash flow")).toBe("Net cash flowGHS 1,499.90You kept 75% of your income");
    expect(stat("Net savings")).toContain("GHS 130.00");
    expect(rows("Spending by category")).toEqual([
      ["Category", "Amount", "Share", "February 2026", "Change"],
      ["Food", "GHS 300.10", "60%", "GHS 400.20", "GHS −100.10"],
      ["No category", "GHS 200.00", "40%", "GHS 0.00", "+GHS 200.00"],
      ["Rent", "GHS 0.00", "0%", "GHS 299.80", "GHS −299.80"],
    ]);
  });

  it("shows income and expenses by category and by account", async () => {
    await openMarch("Income");
    expect(stat("Largest category")).toBe("Largest categorySalaryGHS 2,000.00, 100% of income");
    expect(rows("Income by category")[1][0]).toBe("Salary");
    expect(rows("Income by account")[1]).toEqual(["Main bank", "GHS 2,000.00", "100%", "GHS 1,600.00", "+GHS 400.00"]);

    fireEvent.click(screen.getByRole("button", { name: "Expenses" }));
    expect(stat("Largest category")).toContain("Food");
    expect(rows("Expenses by account")[1][0]).toBe("Old wallet (removed)");
    expect(requests).toHaveLength(1);
  });

  it("shows cash flow below zero as text, never as a bar", async () => {
    await openMarch("Cash flow");
    expect(stat("Change in net cash flow")).toBe("Change in net cash flow+GHS 599.90Compared with February 2026");
    expect(rows("Income and expenses over time").at(-1))
      .toEqual(["2 Mar 2026", "GHS 0.00", "GHS 500.10", "GHS −500.10"]);
    const chart = screen.getByRole("group", { name: /Income and expenses over time/ });
    fireEvent.keyDown(chart, { key: "End" });
    expect(screen.getByRole("status").textContent).toContain("Net cash flow GHS −500.10");
    for (const bar of chart.querySelectorAll<HTMLElement>(".flow-bar")) {
      expect(parseFloat(bar.style.height)).toBeGreaterThanOrEqual(0);
    }
  });

  it("lists every movement of an account, to the last decimal", async () => {
    await openMarch("Accounts");
    expect(rows("Account activity")).toEqual([
      ["Account", "Start", "Income", "Expenses", "Transfers", "Savings", "Other", "End"],
      ["Main bank", "GHS 100.00", "+GHS 2,000.00", "—", "GHS −30.00", "GHS −130.00", "—", "GHS 1,234,567,890,123,456.12345678"],
      ["Old wallet (removed)", "GHS 0.00", "—", "GHS −500.10", "—", "—", "+GHS 500.10", "GHS 0.00"],
    ]);
    expect(stat("Change")).toContain("+GHS 1,234,567,890,123,356.12345678");
    expect(screen.getByText(/Removed accounts are not in the total balance/)).toBeTruthy();
  });

  it("shows savings added, taken out and reached", async () => {
    await openMarch("Savings");
    expect(stat("Saved at the end")).toBe("Saved at the endGHS 210.00GHS 80.00 at the start");
    expect(rows("Goals")[1])
      .toEqual(["Laptop", "GHS 80.00", "GHS 150.00", "GHS 20.00", "GHS 210.00", "GHS 840.00", "25%"]);
  });

  it("does not claim a change when there is nothing to compare with", async () => {
    const alone = amount("2000");
    const without = { ...cedis, compared: false, netCashFlow: alone, income: { ...cedis.income, total: alone } };
    respond = () => ({ ...march, currencies: [without] });
    render(<ReportsPage onOpenAccounts={vi.fn()} />);
    await screen.findByRole("heading", { name: "March 2026" });
    expect(stat("Income")).toBe("IncomeGHS 2,000.00No records by the end of February 2026");

    respond = () => ({ ...march, comparedWith: null, currencies: [without] });
    choose("Compare with", "NONE");
    await waitFor(() => expect(stat("Income")).toBe("IncomeGHS 2,000.00"));
    expect(screen.queryByRole("columnheader", { name: "Change" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Cash flow" }));
    expect(screen.queryByText("Change in net cash flow")).toBeNull();
  });

  it("keeps currencies apart", async () => {
    respond = () => ({ ...march, currencies: [cedis, empty("USD")] });
    render(<ReportsPage onOpenAccounts={vi.fn()} />);
    fireEvent.change(await screen.findByLabelText("Currency"), { target: { value: "USD" } });
    for (const view of ["Summary", "Income", "Expenses", "Cash flow", "Accounts", "Savings"]) {
      fireEvent.click(screen.getByRole("button", { name: view }));
      expect(document.querySelector(".overview-stats")?.textContent).toContain("USD 0.00");
      expect(screen.getByRole("region", { name: "Reports" }).textContent?.replace("GHSUSD", "")).not.toContain("GHS");
    }
  });

  it("downloads the whole report whichever part is open, and prints", async () => {
    await openMarch("Savings");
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
    expect(names).toEqual(["finwatch-report-2026-03-01-to-2026-03-31-GHS.csv"]);
    expect(saved?.type).toContain("text/csv");
    expect(print).toHaveBeenCalledOnce();
  });

  it("writes a spreadsheet that opens safely and holds every part", () => {
    const risky = { ...cedis.expenses.categories[0], name: "=HYPERLINK(\"bad\")" };
    const csv = toCsv(reportRows(april, { ...cedis, expenses: { ...cedis.expenses, categories: [risky] } }));
    expect(csv).toContain("Period,April 2026 (not finished)");
    expect(csv).toContain("Compared with,1 to 10 Mar 2026");
    expect(csv).toContain("Expenses,500.10,700.00,-199.90");
    expect(csv).toContain("\"'=HYPERLINK(\"\"bad\"\")\",300.10,400.20,-100.10,60");
    expect(csv).toContain("2026-03-02,2026-03-02,0.00,500.10,-500.10,0.00,20.00,210.00");
    expect(csv).toContain("Main bank,100.00,0.00,2000.00,0.00,50.00,-80.00,20.00,-150.00,0.00,0.00,1234567890123456.12345678");
    expect(csv).toContain("Laptop,80.00,150.00,20.00,210.00,840.00,25");
    expect(toCsv([["@cmd", "-5", "-5+1", "a,b"]])).toBe("'@cmd,-5,'-5+1,\"a,b\"");
  });

  it("removes old figures while loading, and retries after a failure", async () => {
    await openMarch();
    respond = () => new Response("", { status: 500 });
    fireEvent.click(screen.getByRole("button", { name: "Earlier" }));
    expect(screen.queryByText("GHS 2,000.00")).toBeNull();
    const retry = await screen.findByRole("button", { name: "Try again" });
    expect(screen.queryByRole("button", { name: "Download" })).toBeNull();
    respond = () => march;
    fireEvent.click(retry);
    expect(await screen.findByRole("heading", { name: "March 2026" })).toBeTruthy();
  });

  it("refuses an answer it cannot read", async () => {
    respond = () => ({ currencies: [{ currency: "GHS" }] });
    render(<ReportsPage onOpenAccounts={vi.fn()} />);
    expect(await screen.findByText("FINWATCH returned an invalid report.")).toBeTruthy();
  });

  it("guides someone without records and keeps the choices", async () => {
    respond = () => ({ ...april, currencies: [] });
    const open = vi.fn();
    render(<ReportsPage onOpenAccounts={open} />);
    expect(await screen.findByText("Nothing recorded in this period")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Go to accounts" }));
    expect(open).toHaveBeenCalledOnce();
    expect(screen.getByLabelText("Period")).toBeTruthy();
  });

  it("on a phone leads with net cash flow and opens accounts one by one", async () => {
    usePhone();
    await openMarch();
    const card = document.querySelector(".phone-balance")!;
    expect([...card.querySelectorAll("dt")].map((term) => term.textContent))
      .toEqual(["Net cash flow", "Income", "Expenses", "Net savings"]);
    const items = (region: string) => within(screen.getByRole("region", { name: region }))
      .getAllByRole("listitem").map((item) => item.textContent);
    expect(items("Spending by category")).toEqual([
      "FoodGHS 300.1060% of expenses · GHS 100.10 (25%) less than February 2026",
      "No categoryGHS 200.0040% of expenses · GHS 200.00 more than February 2026",
      "RentGHS 0.00GHS 299.80 (100%) less than February 2026",
    ]);
    fireEvent.click(screen.getByRole("button", { name: "Accounts" }));
    const [bank] = within(screen.getByRole("region", { name: "Account activity" })).getAllByRole("group");
    expect([...bank.querySelectorAll("dt")].map((term) => term.textContent)).toEqual([
      "Start", "Income", "Transfers in", "Transfers out", "Taken from savings", "Moved to savings", "End",
    ]);
    fireEvent.click(screen.getByRole("button", { name: "Savings" }));
    expect(items("Goals")).toEqual(["LaptopGHS 210.0025% of GHS 840.00 · GHS 150.00 added · GHS 20.00 taken out"]);
  });
});

describe("report periods", () => {
  it("finds the first day as the server does", () => {
    expect(periodStart("WEEK", "2026-04-05")).toBe("2026-03-30");
    expect(periodStart("WEEK", "2026-04-06")).toBe("2026-04-06");
    expect(periodStart("QUARTER", "2026-12-31")).toBe("2026-10-01");
    expect(recentPeriods("QUARTER").slice(0, 3)).toEqual(["2026-04-01", "2026-01-01", "2025-10-01"]);
    expect(recentPeriods("WEEK")[1]).toBe("2026-03-30");
    expect(periodName("QUARTER", "2025-10-01")).toBe("Oct to Dec 2025");
    expect(periodName("MONTH", "2024-02-01")).toBe("February 2024");
  });

  it("names dates in the shortest clear way", () => {
    expect(spanName("2026-03-05", "2026-03-05")).toBe("5 Mar 2026");
    expect(spanName("2025-01-01", "2025-12-31")).toBe("2025");
    expect(spanName("2025-05-01", "2026-04-30")).toBe("May 2025 to Apr 2026");
    expect(spanName("2026-02-23", "2026-03-01")).toBe("23 Feb to 1 Mar 2026");
    expect(spanName("2025-12-29", "2026-01-04")).toBe("29 Dec 2025 to 4 Jan 2026");
  });

  it("explains dates that cannot be used", () => {
    expect(datesProblem({ from: "2026-04-11", to: "2026-04-11" })).toContain("future");
    expect(datesProblem({ from: "0202-01-01", to: "2026-04-01" })).toContain("1970");
    expect(datesProblem({ from: "2021-04-01", to: "2026-04-01" })).toBe("");
    expect(datesProblem({ from: "2021-03-31", to: "2026-04-01" })).toContain("5 years");
  });

  it("never gives a percentage where one means nothing", () => {
    expect(changeNote(amount("5", "0", "5"), "GHS", "2025")).toBe("GHS 5.00 more than 2025");
    expect(changeNote(amount("5", "5", "0", "0"), "GHS", "2025")).toBe("Same as 2025");
    expect(changeNote(amount("5"), "GHS", null)).toBe("");
  });
});
