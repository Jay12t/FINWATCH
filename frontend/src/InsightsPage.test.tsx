import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { CurrencySummary } from "./api/dashboardApi";
import { InsightsPage } from "./components/InsightsPage";
import { findInsights, insightRanges, type InsightFigures } from "./utils/insights";
import { divideMoney } from "./utils/money";

const empty: CurrencySummary = {
  currency: "GHS", balance: "0", income: "0", expenses: "0", netCashFlow: "0", saved: "0", step: "DAY",
  candles: [], series: [], spending: [], accounts: [],
};
const month = (from: string, income: string, expenses: string) => ({ from: `${from}-01`, to: `${from}-28`, income, expenses });
const spent = (id: string | null, amount: string, percent = "0") =>
  ({ categoryId: id, categoryName: id, amount, percent });
const figures: InsightFigures = {
  thisMonth: {
    ...empty, expenses: "700", spending: [spent(null, "300", "42.9"), spent("Food", "240.5", "34.4"), spent("Bus", "110", "15.7"), spent("Gym", "49.5", "7")],
  },
  samePoint: { ...empty, expenses: "820.25" },
  usual: {
    ...empty, income: "6000", expenses: "4500", netCashFlow: "1500",
    spending: [spent("Food", "450"), spent("Bus", "300"), spent("Gym", "60")],
  },
  year: {
    ...empty, step: "MONTH",
    series: [
      month("2025-12", "0", "0"), month("2026-01", "2000", "2900"), month("2026-02", "2000", "800"),
      month("2026-03", "2000", "800"),
    ],
  },
};
const ranges = insightRanges("2026-04-10");
const wallet = {
  id: "w", name: "Wallet", type: "CASH_WALLET" as const, accountClass: "ASSET" as const, providerName: null,
  accountNumberLast4: null, currency: "GHS", currentBalance: "-20.5", status: "ACTIVE" as const,
  includeInTracking: true, createdAt: "", updatedAt: "",
};
const found = (changes: Partial<InsightFigures> = {}, accounts = [wallet]) =>
  Object.fromEntries(findInsights({ ...figures, ...changes }, ranges, accounts).map((item) => [item.id, item]));

function dashboard(currencies: unknown[], changes = {}) {
  return new Response(JSON.stringify({
    from: "", to: null, totalAccounts: 1, activeAccounts: 1, excludedAccounts: 0, activeGoals: 0,
    currencies, goals: [], ...changes,
  }));
}

describe("insights from records", () => {
  it("compares with the same day last month, even when that month is shorter", () => {
    expect(ranges).toEqual({
      thisMonth: { from: "2026-04-01" },
      samePoint: { from: "2026-03-01", to: "2026-03-10" },
      usual: { from: "2026-01-01", to: "2026-03-31" },
      year: { from: "2025-04-01", to: "2026-03-31" },
    });
    expect(insightRanges("2026-03-31").samePoint).toEqual({ from: "2026-02-01", to: "2026-02-28" });
    expect(insightRanges("2026-01-05").samePoint).toEqual({ from: "2025-12-01", to: "2025-12-05" });
  });

  it("states each pattern with its exact figures", () => {
    const insights = found();
    expect(insights.pace).toMatchObject({
      title: "You have spent less than this time last month",
      detail: "GHS 700.00 so far this month, and GHS 820.25 by 10 Mar 2026. That is GHS 120.25 less.",
    });
    expect(insights["top-category"]).toMatchObject({
      title: "Food is your biggest category this month", detail: "GHS 240.50, or 34.4% of your expenses.",
    });
    expect(insights.kept).toMatchObject({
      title: "You kept 25% of your income",
      detail: "From Jan 2026 to Mar 2026, you received GHS 6,000.00 and spent GHS 4,500.00.",
    });
    expect(insights["highest-month"].title).toBe("January 2026 was your highest-spending month");
    expect(insights["no-category"].detail).toContain("GHS 300.00 this month");
    expect(insights["below-zero-w"].detail).toContain("GHS −20.50");
  });

  it("points out only clear increases over the usual month", () => {
    const insights = found();
    expect(insights["above-usual-Food"].detail)
      .toBe("GHS 240.50 so far this month. Your average for a whole month is GHS 150.00.");
    // Bus is 10% above its average, which is everyday variation.
    expect(insights["above-usual-Bus"]).toBeUndefined();
    expect(insights["above-usual-Gym"]).toBeDefined();
  });

  it("does not call anything usual without three full months of records", () => {
    const insights = found({ year: { ...empty, series: figures.year!.series.slice(0, 3) } });
    expect(Object.keys(insights)).not.toContain("kept");
    expect(Object.keys(insights).some((id) => id.startsWith("above-usual"))).toBe(false);
    expect(insights["highest-month"]).toBeUndefined();
    expect(insights.pace).toBeDefined();
  });

  it("says so when more was spent than received, or the same was spent", () => {
    expect(found({ usual: { ...figures.usual!, income: "0", netCashFlow: "-4500" } }).kept.title)
      .toBe("You spent more than you received");
    expect(found({ samePoint: { ...empty, expenses: "700.00" } }).pace.title)
      .toBe("You have spent the same as this time last month");
    expect(found({ samePoint: undefined }).pace.title).toContain("more than this time");
  });

  it("ignores debts, untracked accounts and other currencies when looking for negative balances", () => {
    const insights = found({}, [
      { ...wallet, id: "debt", accountClass: "LIABILITY" as never },
      { ...wallet, id: "hidden", includeInTracking: false },
      { ...wallet, id: "usd", currency: "USD" },
      { ...wallet, id: "fine", currentBalance: "5" },
    ]);
    expect(Object.keys(insights).some((id) => id.startsWith("below-zero"))).toBe(false);
  });

  it("shows nothing when there are no records", () => {
    expect(findInsights({ thisMonth: empty, samePoint: empty, usual: empty, year: empty }, ranges, [])).toEqual([]);
  });

  it("averages money exactly before rounding to 2 decimals", () => {
    expect(divideMoney("100", 3)).toBe("33.33");
    expect(divideMoney("0.05", 3)).toBe("0.02");
    expect(divideMoney("1234567890123456.12345678", 3)).toBe("411522630041152.04");
    expect(divideMoney("0", 3)).toBe("0.00");
  });
});

describe("insights page", () => {
  let respond: () => Response;
  let requested: string[];

  beforeEach(() => {
    requested = [];
    respond = () => dashboard([figures.thisMonth, { ...empty, currency: "USD" }]);
    vi.stubGlobal("fetch", vi.fn(async (input: string) => {
      const url = new URL(input, "http://localhost");
      requested.push(url.pathname);
      return url.pathname === "/api/v1/accounts" ? new Response("[]") : respond();
    }));
  });

  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
  });

  const show = () => {
    const props = { onOpenAccounts: vi.fn(), onOpenTransactions: vi.fn() };
    render(<InsightsPage {...props} />);
    return props;
  };

  it("lists insights and explains what is still missing", async () => {
    show();
    expect(screen.getByText("Loading your insights…")).toBeTruthy();
    expect(await screen.findByRole("heading", { name: "Food is your biggest category this month" })).toBeTruthy();
    expect(screen.getByText(/After 3 full months of records/)).toBeTruthy();
    expect(screen.getByText(/not predictions or financial advice/)).toBeTruthy();
    expect(requested.filter((path) => path === "/api/v1/dashboard")).toHaveLength(4);
  });

  it("keeps currencies apart and leads to transactions when one has no records", async () => {
    const { onOpenTransactions } = show();
    fireEvent.change(await screen.findByLabelText("Currency"), { target: { value: "USD" } });

    expect(screen.getByText("Nothing to show yet")).toBeTruthy();
    expect(document.body.textContent).not.toContain("GHS 700");
    fireEvent.click(screen.getByRole("button", { name: "Go to transactions" }));
    expect(onOpenTransactions).toHaveBeenCalled();
  });

  it("guides new users and retries after a failure", async () => {
    respond = () => new Response("", { status: 500 });
    show();
    const retry = await screen.findByRole("button", { name: "Try again" });
    respond = () => dashboard([], { totalAccounts: 0 });
    fireEvent.click(retry);
    expect(await screen.findByText("Start with your first account")).toBeTruthy();
    cleanup();

    respond = () => dashboard([], { excludedAccounts: 1 });
    show();
    expect(await screen.findByText("No tracked accounts")).toBeTruthy();
  });

  it("on a phone shows cards to swipe or step through, most important first", async () => {
    vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    show();
    const track = await screen.findByRole("list", { name: "What your records show" });
    const titles = screen.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent);
    expect(titles[0]).toMatch(/than this time last month|the same as this time last month/);
    expect(track.children[0].textContent).toContain("Most important");
    expect(screen.getAllByText("Most important")).toHaveLength(1);

    // The test browser has no layout, so give the cards the places a phone would.
    Array.from(track.children).forEach((card, index) =>
      Object.defineProperty(card, "offsetLeft", { value: 18 + index * 300 }));
    Object.defineProperty(track, "clientWidth", { value: 390 });
    Object.defineProperty(track, "scrollWidth", { value: 36 + titles.length * 300 });
    const position = (index: number) => screen.getByText(`${index} of ${titles.length}`);

    expect((screen.getByRole("button", { name: "Previous insight" }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(screen.getByRole("button", { name: "Next insight" }));
    expect(track.scrollLeft).toBe(300);
    expect(position(2)).toBeTruthy();

    track.scrollLeft = 10;
    fireEvent.scroll(track);
    expect(position(1)).toBeTruthy();
    track.scrollLeft = 36 + titles.length * 300 - 390;
    fireEvent.scroll(track);
    expect(position(titles.length)).toBeTruthy();
    expect((screen.getByRole("button", { name: "Next insight" }) as HTMLButtonElement).disabled).toBe(true);

    fireEvent.click(screen.getByRole("button", { name: "USD" }));
    expect(screen.getByText("Nothing to show yet")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "GHS" }));
    expect(position(1)).toBeTruthy();
  });
});
