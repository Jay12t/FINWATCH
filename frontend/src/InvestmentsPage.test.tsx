import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { InvestmentsPage } from "./components/InvestmentsPage";

const bitcoin = {
  id: "h1", kind: "CRYPTO", symbol: "bitcoin", code: "BTC", name: "Bitcoin", quantity: "0.01", amountPaid: "5000",
  currency: "GHS", price: "600000", changePercent: "-6.5", value: "6000", dayChange: "-417.11", gain: "1000",
  gainPercent: "20", asOf: "2026-12-26T03:00:00Z",
};
const share = {
  ...bitcoin, id: "h2", kind: "GHANA_SHARE", symbol: "MTNGH", code: "MTNGH", name: "MTNGH", quantity: "100",
  amountPaid: null, price: "6.3", changePercent: "1", value: "630", dayChange: "6.24", gain: null, gainPercent: null,
};
const coin = {
  kind: "CRYPTO", symbol: "bitcoin", code: "BTC", name: "Bitcoin", price: "50000", currency: "USD",
  currencies: ["USD", "GHS"], changePercent: "-6.5", asOf: "2026-12-26T03:00:00Z",
};
const total = { currency: "GHS", value: "6630", dayChange: "-410.87", gain: "1000", withoutPrice: 0 };

let portfolio: { holdings: unknown[]; totals: unknown[] };
let coins: unknown[];
let failing: boolean;
let sent: { method: string; path: string; body: unknown }[];

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

beforeEach(() => {
  portfolio = { holdings: [bitcoin, share], totals: [total] };
  coins = [coin, { ...coin, symbol: "tiny", code: "TINY", name: "Tiny", price: "0.00001234", changePercent: null }];
  failing = false;
  sent = [];
  vi.stubGlobal("fetch", vi.fn(async (input: string, init?: RequestInit) => {
    const url = new URL(input, "http://localhost");
    if (failing) return json({ detail: "No connection." }, 503);
    if (url.pathname === "/api/v1/auth/csrf") return json({ headerName: "X-XSRF-TOKEN", token: "csrf" });
    if (url.pathname === "/api/v1/investments/instruments") {
      return json(url.searchParams.get("kind") === "CRYPTO" ? coins : []);
    }
    if (init?.method && init.method !== "GET") {
      sent.push({ method: init.method, path: url.pathname, body: init.body ? JSON.parse(String(init.body)) : null });
    }
    return json(portfolio);
  }));
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("investments", () => {
  it("shows worth, profit, today's change and big moves", async () => {
    render(<InvestmentsPage defaultCurrency="GHS" />);
    expect(await screen.findByText("GHS 6,630.00")).toBeTruthy();
    expect(screen.getByText("+GHS 1,000.00")).toBeTruthy();
    const shocks = within(screen.getByRole("list", { name: "Big moves today" }));
    expect(shocks.getAllByRole("listitem")).toHaveLength(1);
    expect(shocks.getByText("Bitcoin moved a lot in the last day")).toBeTruthy();
    expect(shocks.getByText("−6.50%")).toBeTruthy();
    expect(screen.getByText("Profit +GHS 1,000.00 (20%)")).toBeTruthy();
    expect(screen.getByText("Add what you paid to see profit or loss")).toBeTruthy();
    expect(screen.getByText("USD 0.00001234")).toBeTruthy();
    expect(screen.getByRole("link", { name: "data provided by CoinGecko" })).toBeTruthy();
  });

  it("says so when there is no price, instead of showing one", async () => {
    portfolio = {
      holdings: [{ ...share, price: null, value: null, changePercent: null, dayChange: null, asOf: null }],
      totals: [{ ...total, value: "0", dayChange: "0", gain: null, withoutPrice: 1 }],
    };
    render(<InvestmentsPage defaultCurrency="GHS" />);
    expect(await screen.findByText("No price now")).toBeTruthy();
    expect(screen.getByText("1 without a price not counted")).toBeTruthy();
  });

  it("adds an investment in the person's own currency", async () => {
    portfolio = { holdings: [], totals: [] };
    render(<InvestmentsPage defaultCurrency="GHS" />);
    fireEvent.click(await screen.findByRole("button", { name: "Add an investment" }));
    const dialog = within(screen.getByRole("dialog"));
    const save = () => fireEvent.click(dialog.getByRole("button", { name: "Add investment" }));
    save();
    expect(dialog.getByRole("alert").textContent).toContain("Choose an investment");
    fireEvent.change(dialog.getByLabelText("Find it"), { target: { value: "btc" } });
    expect(dialog.getAllByRole("radio", { name: /%|given/ })).toHaveLength(1);
    fireEvent.click(dialog.getByRole("radio", { name: /Bitcoin/ }));
    fireEvent.change(dialog.getByLabelText("How much you own"), { target: { value: "0" } });
    save();
    expect(dialog.getByRole("alert").textContent).toContain("how much you own");
    fireEvent.change(dialog.getByLabelText("How much you own"), { target: { value: "0.01" } });
    portfolio = { holdings: [bitcoin], totals: [total] };
    save();
    expect(await screen.findByText("Investment added.")).toBeTruthy();
    expect(sent).toEqual([{
      method: "POST", path: "/api/v1/investments",
      body: { kind: "CRYPTO", symbol: "bitcoin", currency: "GHS", quantity: "0.01", amountPaid: null },
    }]);
  });

  it("refreshes prices every minute and keeps the last ones when that fails", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    render(<InvestmentsPage defaultCurrency="GHS" />);
    await screen.findByText("GHS 6,630.00");
    portfolio = { holdings: [bitcoin, share], totals: [{ ...total, value: "7000" }] };
    await vi.advanceTimersByTimeAsync(60_000);
    expect(await screen.findByText("GHS 7,000.00")).toBeTruthy();
    failing = true;
    await vi.advanceTimersByTimeAsync(60_000);
    expect((await screen.findByRole("alert")).textContent).toContain("may be old");
    expect(screen.getByText("GHS 7,000.00")).toBeTruthy();
  });

  it("removes an investment only after a confirmation", async () => {
    const confirm = vi.fn().mockReturnValueOnce(false).mockReturnValue(true);
    vi.stubGlobal("confirm", confirm);
    render(<InvestmentsPage defaultCurrency="GHS" />);
    fireEvent.click(await screen.findByRole("button", { name: "Remove Bitcoin" }));
    expect(sent).toEqual([]);
    fireEvent.click(screen.getByRole("button", { name: "Remove Bitcoin" }));
    await waitFor(() => expect(sent).toEqual([{ method: "DELETE", path: "/api/v1/investments/h1", body: null }]));
    expect(await screen.findByText("Bitcoin removed.")).toBeTruthy();
  });
});
