import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { axisMaximum } from "./components/IncomeExpenseChart";
import { OverviewPage } from "./components/OverviewPage";
import { localDate } from "./utils/dates";
import { customRange, rangeFor } from "./utils/periods";

// The weekly card loads its own seven days and has its own tests.
vi.mock("./components/WeekSpending", () => ({
  WeekSpending: ({ currency }: { currency: string }) => <p>Week in {currency}</p>,
}));

let dashboardResponse: () => Response;
let historyItems: unknown[];
let accounts: unknown[];
let requests: URL[];

const cedis = {
  currency: "GHS", balance: "1234567890123456.12345678", income: "500", expenses: "100.5", netCashFlow: "399.5",
  saved: "80", step: "DAY",
  series: [
    { from: "2026-03-01", to: "2026-03-01", income: "500", expenses: "0" },
    { from: "2026-03-02", to: "2026-03-02", income: "0", expenses: "100.5" },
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
  spending: [], accounts: [],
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
  dashboardResponse = () => json(dashboard);
  vi.stubGlobal("fetch", vi.fn(async (input: string) => {
    const url = new URL(input, "http://localhost");
    requests.push(url);
    if (url.pathname === "/api/v1/dashboard") return dashboardResponse();
    if (url.pathname === "/api/v1/accounts") return json(accounts);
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

  it("reads the chart by mouse, keyboard and table", async () => {
    show();
    const chart = await screen.findByRole("group", { name: /Income and expenses over time/ });
    fireEvent.keyDown(chart, { key: "ArrowRight" });
    expect(within(chart).getByRole("status").textContent).toBe("1 Mar 2026Income GHS 500.00Expenses GHS 0.00");
    fireEvent.keyDown(chart, { key: "End" });
    expect(within(chart).getByRole("status").textContent).toContain("Expenses GHS 100.50");
    fireEvent.mouseLeave(chart);
    expect(within(chart).queryByRole("status")).toBeNull();
    expect(within(screen.getByRole("table")).getAllByRole("row")).toHaveLength(3);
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

  it("reloads everything for a preset and for custom dates", async () => {
    show();
    await screen.findByText("Total balance");
    expect(sent("/api/v1/dashboard")[0].search).toBe(`?from=${localDate(-29)}`);

    fireEvent.change(screen.getByLabelText("Period"), { target: { value: "last7" } });
    await waitFor(() => expect(sent("/api/v1/dashboard")).toHaveLength(2));
    expect(sent("/api/v1/dashboard")[1].search).toBe(`?from=${localDate(-6)}`);
    expect(sent("/api/v1/transactions")[1].searchParams.get("from")).toBe(localDate(-6));

    fireEvent.change(screen.getByLabelText("Period"), { target: { value: "custom" } });
    fireEvent.change(screen.getByLabelText("From"), { target: { value: "2026-02-10" } });
    fireEvent.change(screen.getByLabelText("To"), { target: { value: "2026-02-01" } });
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    expect(screen.getByRole("alert").textContent).toBe("The start date must not be after the end date.");
    expect(sent("/api/v1/dashboard")).toHaveLength(2);

    fireEvent.change(screen.getByLabelText("To"), { target: { value: "2026-02-20" } });
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    await waitFor(() => expect(sent("/api/v1/dashboard")).toHaveLength(3));
    expect(sent("/api/v1/dashboard")[2].search).toBe("?from=2026-02-10&to=2026-02-20");
    expect(sent("/api/v1/transactions")[2].searchParams.get("to")).toBe("2026-02-20");
  });

  it("keeps currencies apart and lets the user switch", async () => {
    dashboardResponse = () => json({ ...dashboard, currencies: [cedis, dollars] });
    show();
    fireEvent.change(await screen.findByLabelText("Currency"), { target: { value: "USD" } });

    expect(stat("Total balance")).toBe("Total balance—No USD accounts tracked by then");
    expect(screen.getByText("No income or expenses in this period.")).toBeTruthy();
    expect(screen.getByText("No expenses in this period.")).toBeTruthy();
    expect(screen.getByText("No open USD goals in this period.")).toBeTruthy();
    expect(screen.getByText(/never added to another/)).toBeTruthy();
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
    expect(panel.queryByText(/today’s balances/)).toBeNull();
    fireEvent.click(panel.getByRole("button", { name: "Details of Card two" }));
    expect(onOpenAccount).toHaveBeenCalledWith("a2");

    dashboardResponse = () => json({ ...dashboard, to: "2026-03-31" });
    fireEvent.change(screen.getByLabelText("Period"), { target: { value: "previousMonth" } });
    expect(await panel.findByText(/today’s balances, not the period above/)).toBeTruthy();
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
      "Your accounts", "Recent activity", "2 Mar 2026", "Spending by category", "Balance by account", "Savings goals",
      "Income and expenses",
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
    fireEvent.change(screen.getByLabelText("Period"), { target: { value: "today" } });
    expect((await screen.findByRole("alert")).textContent).toContain("Service unavailable.");
    expect(screen.queryByText("Total balance")).toBeNull();
    dashboardResponse = () => json(dashboard);
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText("Total balance")).toBeTruthy();
  });
});

describe("periods", () => {
  it.each([
    [new Date(2026, 2, 31, 23, 30), "2026-03-01", "2026-02-01", "2026-02-28"],
    [new Date(2024, 2, 1, 0, 30), "2024-03-01", "2024-02-01", "2024-02-29"],
    [new Date(2026, 0, 15), "2026-01-01", "2025-12-01", "2025-12-31"],
  ])("finds month boundaries on %s", (now, thisMonth, previousFrom, previousTo) => {
    vi.useFakeTimers();
    vi.setSystemTime(now);
    expect(rangeFor("thisMonth")).toEqual({ from: thisMonth });
    expect(rangeFor("previousMonth")).toEqual({ from: previousFrom, to: previousTo });
    expect(rangeFor("today")).toEqual({ from: localDate() });
  });

  it("checks custom dates", () => {
    expect(customRange("", "2026-01-01")).toBe("Choose a start date and an end date.");
    expect(customRange("2026-01-01", localDate(1))).toBe("Choose dates that are not in the future.");
    expect(customRange("2026-01-01", localDate())).toEqual({ from: "2026-01-01" });
  });

  it("rounds the chart axis up to a clean number", () => {
    expect([0, 0.00000003, 7, 100, 101, 2400].map(axisMaximum)).toEqual([1, 5e-8, 10, 100, 200, 2500]);
  });
});
