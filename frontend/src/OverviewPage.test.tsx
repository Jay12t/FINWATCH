import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { axisRange } from "./components/BalanceChart";
import { axisMaximum } from "./components/IncomeExpenseChart";
import { OverviewPage } from "./components/OverviewPage";
import { localDate } from "./utils/dates";

// The weekly card loads its own seven days and has its own tests.
vi.mock("./components/WeekSpending", () => ({
  WeekSpending: ({ currency }: { currency: string }) => <p>Week in {currency}</p>,
}));

let dashboardResponse: () => Response;
let historyItems: unknown[];
let newsResponse: () => Response;
let accounts: unknown[];
let requests: URL[];

const cedis = {
  currency: "GHS", balance: "1234567890123456.12345678", income: "500", expenses: "100.5", netCashFlow: "399.5",
  saved: "80", step: "DAY",
  series: [
    { from: "2026-03-01", to: "2026-03-01", income: "500", expenses: "0" },
    { from: "2026-03-02", to: "2026-03-02", income: "0", expenses: "100.5" },
  ],
  candles: [
    { from: "2026-03-01", to: "2026-03-01", open: "1000", high: "1500", low: "1000", close: "1500" },
    { from: "2026-03-02", to: "2026-03-02", open: "1500", high: "1500", low: "1300.25", close: "1399.5" },
    { from: "2026-03-03", to: "2026-03-03", open: "1399.5", high: "1399.5", low: "1399.5", close: "1399.5" },
  ],
  spending: [
    { categoryId: "c1", categoryName: "Food", amount: "75.5", percent: "75.1" },
    { categoryId: null, categoryName: null, amount: "25", percent: "24.9" },
  ],
  accounts: [
    { id: "a1", name: "Main bank", type: "BANK", balance: "300", percent: "100" },
    { id: "a2", name: "Loan", type: "BANK", balance: "-150", percent: null },
  ],
};
const dollars = {
  ...cedis, currency: "USD", balance: "70", income: "0", expenses: "0", netCashFlow: "0", saved: "0",
  spending: [], accounts: [], candles: [],
};
const dashboard = {
  from: "2026-03-01", to: null, totalAccounts: 3, activeAccounts: 2, excludedAccounts: 1, activeGoals: 4,
  currencies: [cedis],
  goals: [{
    id: "g1", name: "Laptop", status: "ACTIVE", currency: "GHS", savedAmount: "80", targetAmount: "200",
    percentComplete: "40",
  }],
};
const transaction = {
  id: "t1", type: "EXPENSE", direction: "OUT", description: "Groceries", amount: "75.5", currency: "GHS",
  accountId: "a1", accountName: "Main bank", categoryId: "c1", categoryName: "Food", occurredOn: "2026-03-02",
  postedAt: "2026-03-02T10:00:00", reversalOfTransactionId: null, reversedByTransactionId: null, reversible: true,
};

function accountRecord(id: string, name: string, changes = {}) {
  return {
    id, name, type: "BANK", accountClass: "ASSET", providerName: null, accountNumberLast4: null, currency: "GHS",
    currentBalance: 300, status: "ACTIVE", includeInTracking: true,
    createdAt: "2026-01-01T00:00:00", updatedAt: "2026-03-02T00:00:00", ...changes,
  };
}

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status });
}

function show() {
  const props = { onOpenAccount: vi.fn(), onOpenAccounts: vi.fn(), onOpenReports: vi.fn(), onAddTransaction: vi.fn(), onOpenTransfers: vi.fn(), onOpenTransactions: vi.fn(), onOpenSavings: vi.fn() };
  render(<OverviewPage {...props} />);
  return props;
}

function sent(path: string) {
  return requests.filter((url) => url.pathname === path);
}

function stat(label: string) {
  return screen.getByText(label, { selector: "dt" }).parentElement?.textContent;
}

beforeEach(() => {
  requests = [];
  historyItems = [transaction];
  accounts = [];
  newsResponse = () => json([{
    source: "Federal Reserve", title: "Rates statement", url: "https://www.federalreserve.gov/a.htm",
    publishedAt: "2026-03-02T12:00:00Z",
  }]);
  dashboardResponse = () => json(dashboard);
  vi.stubGlobal("fetch", vi.fn(async (input: string) => {
    const url = new URL(input, "http://localhost");
    requests.push(url);
    if (url.pathname === "/api/v1/dashboard") return dashboardResponse();
    if (url.pathname === "/api/v1/accounts") return json(accounts);
    if (url.pathname === "/api/v1/news/headlines") return newsResponse();
    if (url.pathname === "/api/v1/transactions") {
      return json({ items: historyItems, page: 0, size: 6, totalItems: historyItems.length });
    }
    throw new Error(`Unexpected request: ${url.pathname}`);
  }));
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("overview page", () => {
  it("shows every figure exactly as the server calculated it", async () => {
    show();
    await screen.findByText("Total balance");

    expect(stat("Total balance")).toContain("GHS 1,234,567,890,123,456.12345678");
    expect(stat("Income")).toContain("GHS 500.00");
    expect(stat("Expenses")).toContain("GHS 100.50");
    expect(stat("Net cash flow")).toContain("GHS 399.50");
    expect(stat("Saved in goals")).toContain("GHS 80.00");
    expect(stat("Active accounts")).toContain("21 excluded from tracking");
    expect(stat("Active goals")).toContain("4");
  });

  it("shows spending, account balances and goal progress with their values", async () => {
    show();
    const spending = within(await screen.findByRole("list", { name: "Spending by category" }));
    expect(spending.getByText("Food")).toBeTruthy();
    expect(spending.getByText("75.1% of expenses")).toBeTruthy();
    expect(spending.getByText("No category")).toBeTruthy();
    const accounts = within(screen.getByRole("list", { name: "Balance by account" }));
    expect(accounts.getByText("GHS −150.00")).toBeTruthy();
    expect(accounts.getByText("Owed or overdrawn")).toBeTruthy();
    const goals = within(screen.getByRole("list", { name: "Savings goals progress" }));
    expect(goals.getByText("40%")).toBeTruthy();
    expect(goals.getByText("GHS 80.00 of GHS 200.00")).toBeTruthy();
  });

  it("works out what the money could do from the records alone", async () => {
    show();
    const list = within(await screen.findByRole("list", { name: "What your money could do" }));
    expect(list.getByText("You kept GHS 399.50")).toBeTruthy();
    expect(list.getByText(/covers the GHS 120.00 Laptop still needs/)).toBeTruthy();
    expect(list.getByText("10% less on Food would have left you GHS 7.55")).toBeTruthy();
    expect(list.getByText(/6% of the GHS 120.00 Laptop still needs/)).toBeTruthy();
    expect(screen.getByText(/Not financial advice/)).toBeTruthy();
  });

  it("links each headline to its publisher, and does without news when it fails", async () => {
    show();
    const link = await screen.findByRole("link", { name: /Federal Reserve · 2 Mar 2026.*Rates statement/ });
    expect(link.getAttribute("href")).toBe("https://www.federalreserve.gov/a.htm");
    expect(link.getAttribute("rel")).toBe("noopener noreferrer");
    cleanup();

    newsResponse = () => json({}, 500);
    show();
    expect(await screen.findByText("News is not available right now.")).toBeTruthy();
    expect(screen.getByText("Total balance")).toBeTruthy();
  });

  it("reads the chart by mouse, keyboard and table", async () => {
    show();
    const chart = await screen.findByRole("group", { name: /Income and expenses over time/ });
    fireEvent.keyDown(chart, { key: "ArrowRight" });
    expect(within(chart).getByRole("status").textContent).toBe("1 Mar 2026Income GHS 500.00Expenses GHS 0.00");
    fireEvent.keyDown(chart, { key: "End" });
    expect(within(chart).getByRole("status").textContent).toContain("Expenses GHS 100.50");
    fireEvent.mouseLeave(chart);
    expect(within(chart).queryByRole("status")).toBeNull();
    expect(within(within(screen.getByRole("region", { name: "Income and expenses" })).getByRole("table")).getAllByRole("row")).toHaveLength(3);
  });

  it("lists recent activity from tracked accounts and links to the full history", async () => {
    const { onOpenTransactions, onOpenSavings } = show();
    const recent = within(await screen.findByRole("list", { name: "Recent transactions" }));
    expect(recent.getByText("Groceries")).toBeTruthy();
    expect(recent.getByText("2 Mar 2026 · Main bank · Expense · Food")).toBeTruthy();
    expect(recent.getByText("−GHS 75.50")).toBeTruthy();
    expect(recent.queryByRole("button")).toBeNull();
    expect(sent("/api/v1/transactions")[0].searchParams.get("trackedOnly")).toBe("true");
    fireEvent.click(screen.getByRole("button", { name: "View all transactions" }));
    fireEvent.click(screen.getByRole("button", { name: "View savings" }));
    expect(onOpenTransactions).toHaveBeenCalledOnce();
    expect(onOpenSavings).toHaveBeenCalledOnce();
  });

  it("shows how the balance moved as candles", async () => {
    show();
    const panel = within(await screen.findByRole("region", { name: "How your money is moving" }));
    expect(panel.getByText("Up GHS 399.50").parentElement?.textContent).toBe("Up GHS 399.50 (40.0%)");
    const chart = panel.getByRole("group", { name: /Total balance over time/ });
    expect([...chart.querySelectorAll(".candle-body")].map((body) => body.className))
      .toEqual(["candle-body candle-up", "candle-body candle-down", "candle-body candle-flat"]);
    fireEvent.keyDown(chart, { key: "ArrowRight" });
    fireEvent.keyDown(chart, { key: "ArrowRight" });
    expect(within(chart).getByRole("status").textContent).toBe(
      "2 Mar 2026Started GHS 1,500.00Highest GHS 1,500.00Lowest GHS 1,300.25Ended GHS 1,399.50",
    );
    expect(within(panel.getByRole("table")).getAllByRole("row")).toHaveLength(4);
  });

  it("reloads everything for the period chosen on the chart", async () => {
    show();
    await screen.findByText("Total balance");
    expect(screen.queryByText("Last 30 days")).toBeNull();
    expect(sent("/api/v1/dashboard")[0].search).toBe(`?from=${localDate(-29)}`);
    expect(screen.getByRole("button", { name: "1 month" }).getAttribute("aria-pressed")).toBe("true");

    fireEvent.click(screen.getByRole("button", { name: "1 week" }));
    await waitFor(() => expect(sent("/api/v1/dashboard")).toHaveLength(2));
    expect(sent("/api/v1/dashboard")[1].search).toBe(`?from=${localDate(-6)}`);
    expect(sent("/api/v1/transactions")[1].searchParams.get("from")).toBe(localDate(-6));
    fireEvent.click(screen.getByRole("button", { name: "1 year" }));
    await waitFor(() => expect(sent("/api/v1/dashboard")[2].search).toBe(`?from=${localDate(-364)}`));
  });

  it("keeps currencies apart and lets the user switch", async () => {
    dashboardResponse = () => json({ ...dashboard, currencies: [cedis, dollars] });
    show();
    fireEvent.change(await screen.findByLabelText("Currency"), { target: { value: "USD" } });

    expect(stat("Total balance")).toBe("Total balance—No USD accounts tracked");
    expect(screen.getByText("No income or expenses in this period.")).toBeTruthy();
    expect(screen.getByText("No expenses in this period.")).toBeTruthy();
    expect(screen.getByText("No open USD goals in this period.")).toBeTruthy();
    expect(screen.getByText(/never added to another/)).toBeTruthy();
    expect(screen.getByText("Your chart starts when you track a USD account.")).toBeTruthy();
  });

  it("shows cards for up to three tracked accounts in the chosen currency", async () => {
    accounts = [
      accountRecord("a1", "Card one"), accountRecord("a2", "Card two"),
      accountRecord("x1", "Dollar card", { currency: "USD" }),
      accountRecord("x2", "Excluded card", { includeInTracking: false }),
      accountRecord("a3", "Card three"), accountRecord("a4", "Card four"),
    ];
    const { onOpenAccount } = show();

    const panel = within(await screen.findByRole("region", { name: "Your accounts" }));
    expect(panel.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent))
      .toEqual(["Card one", "Card two", "Card three"]);
    fireEvent.click(panel.getByRole("button", { name: "Details of Card two" }));
    expect(onOpenAccount).toHaveBeenCalledWith("a2");
  });

  it("puts the balance and quick actions first on a phone, with every figure kept", async () => {
    vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    accounts = [accountRecord("a1", "Card one")];
    const props = show();
    await screen.findByText("Total balance");

    expect(stat("Total balance")).toBe("Total balanceGHS 1,234,567,890,123,456.12345678Now");
    expect(stat("Income")).toBe("IncomeGHS 500.00");
    expect(stat("Expenses")).toBe("ExpensesGHS 100.50");
    expect(stat("Net cash flow")).toContain("GHS 399.50");
    expect(stat("Saved in goals")).toContain("GHS 80.00");
    expect(stat("Active accounts")).toContain("2");
    expect(stat("Active goals")).toContain("4");
    expect(screen.getAllByRole("region").map((region) => region.getAttribute("aria-label")).slice(1)).toEqual([
      "How your money is moving", "What your money could do", "Your accounts", "Spending by category", "Balance by account", "Savings goals",
      "Recent activity", "2 Mar 2026", "Financial news", "Income and expenses",
    ]);

    const actions = within(screen.getByRole("group", { name: "Quick actions" }));
    for (const [name, opened] of [
      ["Add", props.onAddTransaction], ["Transfer", props.onOpenTransfers],
      ["Save", props.onOpenSavings], ["Reports", props.onOpenReports],
    ] as const) {
      fireEvent.click(actions.getByRole("button", { name }));
      expect(opened).toHaveBeenCalledOnce();
    }
  });

  it("guides new users without showing any figures", async () => {
    dashboardResponse = () => json({
      ...dashboard, totalAccounts: 0, activeAccounts: 0, excludedAccounts: 0, activeGoals: 0, currencies: [], goals: [],
    });
    historyItems = [];
    const { onOpenAccounts } = show();
    fireEvent.click(await screen.findByRole("button", { name: "Add an account" }));
    expect(onOpenAccounts).toHaveBeenCalledOnce();
    expect(screen.queryByText(/GHS/)).toBeNull();
  });

  it("explains when every account is excluded and nothing happened", async () => {
    dashboardResponse = () => json({ ...dashboard, totalAccounts: 1, currencies: [], goals: [] });
    historyItems = [];
    show();
    expect(await screen.findByText("No tracked accounts")).toBeTruthy();
    expect(screen.getByText("No transactions in this period.")).toBeTruthy();
  });

  it("removes old figures when loading fails, then retries", async () => {
    show();
    await screen.findByText("Total balance");
    dashboardResponse = () => json({ detail: "Service unavailable." }, 503);
    fireEvent.click(screen.getByRole("button", { name: "1 week" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Service unavailable.");
    expect(screen.queryByText("Total balance")).toBeNull();
    dashboardResponse = () => json(dashboard);
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText("Total balance")).toBeTruthy();
  });
});

describe("chart axes", () => {
  it("rounds the chart axis up to a clean number", () => {
    expect([0, 0.00000003, 7, 100, 101, 2400].map(axisMaximum)).toEqual([1, 5e-8, 10, 100, 200, 2500]);
  });

  it("frames the candles closely, without going below zero for nothing", () => {
    expect(axisRange(1000, 1500)).toEqual([800, 1600]);
    expect(axisRange(0, 90)).toEqual([0, 100]);
    expect(axisRange(-40, 60)[0]).toBeLessThan(-40);
    const [from, to] = axisRange(500, 500);
    expect(from).toBeLessThan(500);
    expect(to).toBeGreaterThan(500);
  });
});
