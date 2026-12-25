import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { FinancialAccount } from "./api/accountApi";
import { AccountCard, type AccountConnection } from "./components/AccountCard";

const account: FinancialAccount = {
  id: "account-1",
  name: "Everyday",
  type: "BANK",
  accountClass: "ASSET",
  providerName: "Example Bank",
  accountNumberLast4: "0427",
  currency: "GHS",
  currentBalance: "1250.50000001",
  status: "ACTIVE",
  includeInTracking: true,
  createdAt: "2026-01-01T00:00:00",
  updatedAt: "2026-03-02T10:00:00",
};
const now = new Date("2026-03-05T12:00:00Z");
const connection: AccountConnection = {
  status: "CONNECTED",
  holderName: "T. EXAMPLE",
  lastSyncedAt: "2026-03-05T11:00:00Z",
  availableBalance: "1100",
  pendingAmount: "-150.5",
};

function show(changes: Partial<FinancialAccount> = {}, connected?: AccountConnection) {
  render(<AccountCard account={{ ...account, ...changes }} connection={connected} holderName="Taylor Example" />);
  return document.querySelector(".money-card")?.textContent ?? "";
}

beforeEach(() => {
  window.localStorage.clear();
  vi.useFakeTimers({ now, toFake: ["Date"] });
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.restoreAllMocks();
  window.localStorage.clear();
});

describe("account card", () => {
  it("shows a manual account as the user's own entry, never as provider data", () => {
    const text = show();

    expect(screen.getByRole("heading", { name: "Everyday" })).toBeTruthy();
    for (const expected of [
      "Example Bank", "Added by you", "•••• 0427", "Current balance", "GHS 1,250.50000001",
      "Taylor Example", "Bank account", "Active", "Last changed 2 Mar 2026",
    ]) expect(text).toContain(expected);
    expect(text).not.toMatch(/Connected|Available|Updated|verified/i);
  });

  it("leaves out what is unknown instead of inventing it", () => {
    const text = show({ accountNumberLast4: null, providerName: null, accountClass: "LIABILITY" });

    expect(text).not.toContain("••••");
    expect(text).toContain("Balance owed");
    expect(document.querySelector("img")).toBeNull();
  });

  it("hides the balance on every card for that account and remembers it", () => {
    show();
    show();
    fireEvent.click(screen.getAllByRole("button", { name: "Hide balance of Everyday" })[0]);

    expect(document.body.textContent).not.toContain("1,250");
    expect(screen.getAllByText("Balance hidden")).toHaveLength(2);
    cleanup();
    expect(show()).not.toContain("1,250");
    expect(window.localStorage.getItem("finwatch.hiddenBalances")).toBe("account-1");

    fireEvent.click(screen.getByRole("button", { name: "Show balance of Everyday" }));
    expect(screen.getByText("GHS 1,250.50000001")).toBeTruthy();
  });

  it("still shows the balance when the browser blocks storage", () => {
    vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("blocked");
    });
    expect(show()).toContain("GHS 1,250.50000001");
  });

  it("separates available, ledger and pending amounts on a connected account", () => {
    const text = show({}, connection);

    for (const expected of [
      "Connected", "Available balance", "GHS 1,100.00", "Ledger balance GHS 1,250.50000001",
      "Pending GHS −150.50", "T. EXAMPLE",
    ]) expect(text).toContain(expected);
    expect(text).toMatch(/Updated 5 Mar 2026/);
    expect(text).not.toContain("Added by you");

    fireEvent.click(screen.getByRole("button", { name: "Hide balance of Everyday" }));
    expect(document.body.textContent).not.toMatch(/1,100|1,250|150\.50/);
  });

  it("falls back to the ledger balance when the provider sends no available balance", () => {
    const text = show({}, { ...connection, availableBalance: null, pendingAmount: null });
    expect(text).toContain("Current balance");
    expect(text).toContain("GHS 1,250.50000001");
    expect(text).not.toMatch(/Available|Pending|Ledger/);
  });

  it("says when connected figures are old", () => {
    expect(show({}, { ...connection, lastSyncedAt: "2026-03-03T11:00:00Z" })).toContain("May be out of date");
  });

  it.each([
    ["SYNC_FAILED", "Update failed"],
    ["EXPIRED", "Permission expired"],
    ["DISCONNECTED", "Disconnected"],
  ] as const)("shows the last known balance when the connection is %s", (status, label) => {
    const text = show({}, { ...connection, status });
    expect(text).toContain(label);
    expect(text).toContain("Last known balance");
    expect(text).toContain("No longer updating");
    expect(text).not.toContain("Available balance");
  });

  it("says when a provider has never sent an update", () => {
    expect(show({}, { ...connection, lastSyncedAt: null })).toContain("Never updated by the provider");
  });
});
