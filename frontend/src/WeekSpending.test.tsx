import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { WeekSpending } from "./components/WeekSpending";

const expense = (id: string, description: string, amount: string, changes = {}) => ({
  id, type: "EXPENSE", direction: "OUT", description, amount, currency: "GHS", accountId: "a", accountName: "Bank",
  categoryId: null, categoryName: null, occurredOn: "2026-03-12", postedAt: "", reversalOfTransactionId: null,
  reversedByTransactionId: null, reversible: true, ...changes,
});
let expenses: string;
let series: { from: string; to: string; income: string; expenses: string }[];
let fail: boolean;
let requests: URL[];

beforeEach(() => {
  vi.useFakeTimers({ now: new Date(2026, 2, 13, 12), toFake: ["Date"] }); // A Friday.
  fail = false;
  requests = [];
  expenses = "1405.50";
  series = [
    { from: "2026-03-09", to: "2026-03-09", income: "0", expenses: "1200.25" },
    { from: "2026-03-12", to: "2026-03-12", income: "90", expenses: "205.25" },
  ];
  vi.stubGlobal("fetch", vi.fn(async (input: string) => {
    const url = new URL(input, "http://localhost");
    requests.push(url);
    if (fail) return new Response("", { status: 500 });
    return new Response(JSON.stringify(url.pathname === "/api/v1/dashboard"
      ? { currencies: [{ currency: "GHS", balance: "0", expenses, series, candles: [] }], goals: [] }
      : { items: [
        expense("r", "Reversed", "9", { reversedByTransactionId: "x" }), expense("d", "Dollars", "9", { currency: "USD" }),
        expense("1", "Groceries", "205.25"), expense("2", "Rent", "1200.25"), expense("3", "Older", "1"),
      ] }));
  }));
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("weekly spending card", () => {
  it("shows the exact total, daily average and latest real expenses", async () => {
    const onOpenReports = vi.fn();
    render(<WeekSpending currency="GHS" onOpenReports={onOpenReports} />);

    expect(await screen.findByText("1,405.50")).toBeTruthy();
    expect(screen.getByText("Spent 7 Mar 2026 to 13 Mar 2026")).toBeTruthy();
    expect(screen.getByText("Avg. GHS 200.79")).toBeTruthy();
    expect(within(screen.getByRole("list", { name: "Latest expenses" })).getAllByRole("listitem")
      .map((item) => item.textContent)).toEqual(["GroceriesGHS 205.25", "RentGHS 1,200.25"]);
    expect(requests.map((url) => url.searchParams.get("from"))).toEqual(["2026-03-07", "2026-03-07"]);
    fireEvent.click(screen.getByRole("button", { name: /Full stats/ }));
    expect(onOpenReports).toHaveBeenCalled();
  });

  it("draws all seven days, marks the highest, and shows a day's amount when tapped", async () => {
    render(<WeekSpending currency="GHS" onOpenReports={vi.fn()} />);
    await screen.findByText("1,405.50");
    const bars = [...document.querySelectorAll<HTMLElement>(".week-card-bar")];
    expect([...document.querySelectorAll(".week-card-days span")].map((day) => day.textContent))
      .toEqual(["Sa", "Su", "Mo", "Tu", "We", "Th", "Fr"]);
    expect(bars.map((bar) => Math.round(parseFloat(bar.style.height)))).toEqual([0, 0, 100, 0, 0, 17, 0]);
    expect(bars.map((bar) => bar.querySelector(".week-card-dot") !== null).indexOf(true)).toBe(2);

    const thursday = screen.getByRole("button", { name: "12 Mar 2026: GHS 205.25" });
    fireEvent.click(thursday);
    expect(screen.getByText("205.25")).toBeTruthy();
    expect(screen.getByText("Spent on 12 Mar 2026")).toBeTruthy();
    fireEvent.click(thursday);
    expect(screen.getByText("1,405.50")).toBeTruthy();
  });

  it("says so when nothing was spent, and retries after a failure", async () => {
    fail = true;
    render(<WeekSpending currency="GHS" onOpenReports={vi.fn()} />);
    const retry = await screen.findByRole("button", { name: "Try again" });
    fail = false;
    expenses = "0";
    series = [];
    fireEvent.click(retry);

    expect(await screen.findByText("Nothing spent in the last 7 days.")).toBeTruthy();
    expect(screen.queryByText(/Avg\./)).toBeNull();
    expect(screen.queryByRole("list")).toBeNull();
  });
});
