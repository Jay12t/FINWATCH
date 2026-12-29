import { afterEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { AccountsPage } from "./components/AccountsPage";

// Connections have their own tests in ConnectAccounts.test.tsx.
vi.mock("./api/connectionApi", async (original) => ({
  ...(await original<typeof import("./api/connectionApi")>()),
  listConnections: async () => [],
  listInstitutions: async () => [],
  listConnectableCountries: async () => [],
}));

/** A closed form leaves its place in the browser history a moment later. */
function formHistoryCleared() {
  return waitFor(() => expect(window.history.state?.finwatchForm).toBeUndefined());
}

afterEach(async () => {
  cleanup();
  await formHistoryCleared();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

function accountJson({
  balance = "1250.50000001",
  includeInTracking = true,
  status = "ACTIVE",
}: {
  balance?: string;
  includeInTracking?: boolean;
  status?: string;
} = {}) {
  return `{
    "id":"account-1",
    "name":"Primary bank",
    "type":"BANK",
    "accountClass":"ASSET",
    "providerName":"Example Bank",
    "currency":"GHS",
    "currentBalance":${balance},
    "status":"${status}",
    "includeInTracking":${includeInTracking},
    "createdAt":"2026-01-01T00:00:00",
    "updatedAt":"2026-01-01T00:00:00"
  }`;
}

function csrfResponse() {
  return new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 });
}

describe("financial account interactions", () => {
  it("closes the account form with the browser's Back and stays on Accounts", async () => {
    vi.stubGlobal("fetch", vi.fn().mockImplementation(async () => new Response("[]", { status: 200 })));
    render(<AccountsPage />);
    fireEvent.click(await screen.findByRole("button", { name: "Add account" }));
    expect(screen.getByRole("dialog")).toBeTruthy();
    const address = window.location.href;

    window.history.back();

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(window.location.href).toBe(address);
  });

  it("starts at zero when the balance is left empty", async () => {
    const fetchMock = vi.fn().mockImplementation(async (input: RequestInfo | URL, init?: RequestInit) => (
      String(input).includes("csrf")
        ? new Response('{"headerName":"X-XSRF-TOKEN","token":"csrf"}', { status: 200 })
        : init?.method === "POST"
          ? new Response(accountJson({ balance: "0" }), { status: 201 })
          : new Response("[]", { status: 200 })
    ));
    vi.stubGlobal("fetch", fetchMock);
    render(<AccountsPage defaultCurrency="GHS" />);
    fireEvent.click(await screen.findByRole("button", { name: "Add account" }));
    const dialog = within(screen.getByRole("dialog"));
    fireEvent.change(dialog.getByLabelText("Account name"), { target: { value: "Wallet" } });
    fireEvent.click(dialog.getByRole("button", { name: "Add account" }));

    await waitFor(() => expect(fetchMock.mock.calls.some(([, init]) => (
      String(init?.body).includes('"currentBalance":0,')
    ))).toBe(true));
  });

  it("offers the banks and mobile money of the person's country", async () => {
    const institutions = [{ kind: "BANK", name: "GCB Bank" }, { kind: "MOBILE_MONEY", name: "MTN MoMo" }];
    vi.stubGlobal("fetch", vi.fn().mockImplementation(async (input: RequestInfo | URL) => new Response(
      String(input).endsWith("/countries/GH") ? JSON.stringify({ institutions })
        : String(input).endsWith("/countries/US") ? '{"institutions":[{"kind":"BANK","name":"Chase"}]}' : "[]",
      { status: 200 },
    )));
    const options = (label: string) => within(within(screen.getByRole("dialog")).getByLabelText(label))
      .getAllByRole("option").map((option) => option.textContent);
    render(<AccountsPage countryCode="GH" defaultCurrency="GHS" />);
    fireEvent.click(await screen.findByRole("button", { name: "Add account" }));
    await screen.findByLabelText("Bank (optional)");
    expect(options("Bank (optional)")).toEqual(["Choose from the list", "GCB Bank", "Not listed, I’ll type it"]);
    fireEvent.change(screen.getByLabelText("Account type"), { target: { value: "MOBILE_MONEY" } });
    expect(options("Mobile money service (optional)")).toContain("MTN MoMo");
    fireEvent.change(screen.getByLabelText("Mobile money service (optional)"), { target: { value: "typed" } });
    fireEvent.change(screen.getByLabelText("Its name"), { target: { value: "Another" } });
    expect((screen.getByLabelText("Its name") as HTMLInputElement).value).toBe("Another");
    cleanup();
    await formHistoryCleared();

    render(<AccountsPage countryCode="US" defaultCurrency="USD" />);
    fireEvent.click(await screen.findByRole("button", { name: "Add account" }));
    await screen.findByLabelText("Bank (optional)");
    expect(options("Bank (optional)")).toContain("Chase");
    expect(options("Account type")).not.toContain("Mobile money");
    expect((screen.getByLabelText("Currency code") as HTMLInputElement).value).toBe("USD");
  });

  it("creates an account with an exact manually entered balance", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response("[]", { status: 200 }))
      .mockResolvedValueOnce(csrfResponse())
      .mockResolvedValueOnce(new Response(accountJson({ balance: "1234567890123456.12345678" }), { status: 201 }))
      .mockResolvedValueOnce(new Response(`[${accountJson({ balance: "1234567890123456.12345678" })}]`, { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    render(<AccountsPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Add your first account" }));
    const dialog = screen.getByRole("dialog", { name: "Add an account" });
    fireEvent.change(within(dialog).getByLabelText("Account name"), { target: { value: "Primary bank" } });
    fireEvent.change(within(dialog).getByLabelText("Bank or provider (optional)"), { target: { value: "Example Bank" } });
    fireEvent.change(within(dialog).getByLabelText("Currency code"), { target: { value: "ghs" } });
    fireEvent.change(within(dialog).getByLabelText("Starting balance (optional)"), { target: { value: "1234567890123456.12345678" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Add account" }));

    expect(await screen.findByText("Account added.")).toBeTruthy();
    expect(screen.getByText("GHS 1,234,567,890,123,456.12345678")).toBeTruthy();
    const body = String(fetchMock.mock.calls[2][1]?.body);
    expect(body).toContain('"currentBalance":1234567890123456.12345678');
    expect(body).not.toContain("tenantId");
    expect(body).toContain('"accountNumberLast4":null');
  });

  it("keeps only the last four digits when a full number is pasted", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(`[${accountJson()}]`, { status: 200 }))
      .mockResolvedValueOnce(csrfResponse())
      .mockResolvedValue(new Response(`[${accountJson()}]`, { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    render(<AccountsPage />);
    fireEvent.click(await screen.findByRole("button", { name: "Edit" }));
    const dialog = within(screen.getByRole("dialog", { name: "Edit account" }));
    const digits = dialog.getByLabelText<HTMLInputElement>(/Last 4 digits/);

    fireEvent.change(digits, { target: { value: "12" } });
    fireEvent.click(dialog.getByRole("button", { name: "Save changes" }));
    expect(dialog.getByRole("alert").textContent).toContain("exactly the last 4 digits");
    expect(fetchMock).toHaveBeenCalledTimes(1);

    fireEvent.change(digits, { target: { value: "1234 5678 0427" } });
    expect(digits.value).toBe("0427");
    fireEvent.click(dialog.getByRole("button", { name: "Save changes" }));
    await screen.findAllByRole("button", { name: "Edit" });
    const body = String(fetchMock.mock.calls[2][1]?.body);
    expect(body).toContain('"accountNumberLast4":"0427"');
    expect(body).not.toContain("1234");

    cleanup();
    fetchMock.mockImplementation(async () => new Response(`[${accountJson()}]`, { status: 200 }));
    render(<AccountsPage />);
    fireEvent.click(await screen.findByRole("button", { name: "Edit" }));
    fireEvent.change(screen.getByLabelText("Account type"), { target: { value: "CASH_WALLET" } });
    expect(screen.queryByLabelText(/Last 4 digits/)).toBeNull();
  });

  it("opens the account named in the link and leads to its transactions", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(`[${accountJson()}]`, { status: 200 })));
    const onOpenTransactions = vi.fn();
    render(<AccountsPage initialAccountId="account-1" onOpenTransactions={onOpenTransactions} />);

    const dialog = within(await screen.findByRole("dialog", { name: "Primary bank" }));
    fireEvent.click(dialog.getByRole("button", { name: "View transactions" }));
    expect(onOpenTransactions).toHaveBeenCalledWith("account-1");
  });

  it("stacks accounts on a phone and opens one at a time with all its actions", async () => {
    vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    const second = accountJson({ balance: "20", status: "INACTIVE" })
      .replace("account-1", "account-2").replace("Primary bank", "Old wallet").replace('"BANK"', '"MOBILE_MONEY"');
    vi.stubGlobal("fetch", vi.fn(async () => new Response(`[${accountJson()},${second}]`, { status: 200 })));
    const onOpenTransactions = vi.fn();
    render(<AccountsPage onOpenTransactions={onOpenTransactions} />);

    const wallet = within(await screen.findByRole("list", { name: "Your accounts" }));
    const bank = wallet.getByRole("button", { name: /Primary bank.*GHS 1,250\.50000001/ });
    const old = wallet.getByRole("button", { name: /Old wallet.*Inactive/ });
    expect(wallet.getAllByRole("button")).toHaveLength(2);

    fireEvent.click(bank);
    expect(bank.getAttribute("aria-expanded")).toBe("true");
    expect(wallet.getByText("Included in totals")).toBeTruthy();
    for (const name of ["Details", "Transactions", "Edit", "Deactivate", "Exclude", "Remove"]) {
      expect(wallet.getByRole("button", { name })).toBeTruthy();
    }
    fireEvent.click(wallet.getByRole("button", { name: "Hide balance of Primary bank" }));
    expect(bank.textContent).toContain("Balance hidden");
    expect(bank.textContent).not.toContain("1,250");
    fireEvent.click(wallet.getByRole("button", { name: "Show balance of Primary bank" }));

    fireEvent.click(old);
    expect(bank.getAttribute("aria-expanded")).toBe("false");
    fireEvent.click(wallet.getByRole("button", { name: "Transactions" }));
    expect(onOpenTransactions).toHaveBeenCalledWith("account-2");
    expect(wallet.getByRole("button", { name: "Activate" })).toBeTruthy();
    fireEvent.click(old);
    expect(wallet.queryByRole("button", { name: "Details" })).toBeNull();
  });

  it("toggles tracking without removing the account or changing its balance", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(`[${accountJson()}]`, { status: 200 }))
      .mockResolvedValueOnce(csrfResponse())
      .mockResolvedValueOnce(new Response(accountJson({
        balance: "1250.50000001",
        includeInTracking: false,
      }), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    render(<AccountsPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Exclude" }));

    expect(await screen.findByText("Account excluded from tracking.")).toBeTruthy();
    expect(screen.getByText("GHS 1,250.50000001")).toBeTruthy();
    expect(screen.getByText("Excluded from tracking")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Primary bank" })).toBeTruthy();
  });

  it("deactivates an account without erasing its recorded balance", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(`[${accountJson()}]`, { status: 200 }))
      .mockResolvedValueOnce(csrfResponse())
      .mockResolvedValueOnce(new Response(accountJson({
        balance: "1250.50000001",
        status: "INACTIVE",
      }), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    render(<AccountsPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Deactivate" }));

    expect(await screen.findByText("Account deactivated.")).toBeTruthy();
    expect(screen.getByText("GHS 1,250.50000001")).toBeTruthy();
    expect(screen.getByText("Inactive")).toBeTruthy();
  });

  it("updates account details through the tenant-scoped account endpoint", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(`[${accountJson()}]`, { status: 200 }))
      .mockResolvedValueOnce(csrfResponse())
      .mockResolvedValueOnce(new Response(accountJson().replace("Primary bank", "Updated bank"), { status: 200 }))
      .mockResolvedValueOnce(new Response(`[${accountJson().replace("Primary bank", "Updated bank")}]`, { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    render(<AccountsPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Edit" }));
    const dialog = screen.getByRole("dialog", { name: "Edit account" });
    fireEvent.change(within(dialog).getByLabelText("Account name"), { target: { value: "Updated bank" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Save changes" }));

    expect(await screen.findByText("Account details updated.")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Updated bank" })).toBeTruthy();
    const [url, init] = fetchMock.mock.calls[2];
    expect(String(url)).toContain("/api/v1/accounts/account-1");
    expect(init?.method).toBe("PUT");
    expect(String(init?.body)).toContain('"name":"Updated bank"');
  });

  it("removes an account with money in it after confirmation, then restores it", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(`[${accountJson()}]`, { status: 200 }))
      .mockResolvedValueOnce(csrfResponse())
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(new Response(`[${accountJson({ status: "ARCHIVED", includeInTracking: false })}]`, { status: 200 }))
      .mockResolvedValueOnce(csrfResponse())
      .mockResolvedValueOnce(new Response(accountJson(), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValue(true);
    render(<AccountsPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Remove" }));
    expect(fetchMock).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole("button", { name: "Remove" }));

    const removed = within(await screen.findByRole("region", { name: "Removed accounts" }));
    expect(confirm).toHaveBeenCalledTimes(2);
    expect(fetchMock.mock.calls[2][1]?.method).toBe("DELETE");
    expect(removed.getByText("GHS 1,250.50000001")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Details" })).toBeNull();
    expect(screen.getByRole("heading", { name: "No accounts yet" })).toBeTruthy();

    fireEvent.click(removed.getByRole("button", { name: "Restore Primary bank" }));
    expect(await screen.findByText("Account restored.")).toBeTruthy();
    expect(String(fetchMock.mock.calls[5][0])).toContain("/api/v1/accounts/account-1/restore");
    expect(screen.queryByRole("region", { name: "Removed accounts" })).toBeNull();
    expect(screen.getByRole("button", { name: "Details" })).toBeTruthy();
  });

  it("shows a real account details card and lets the user flip it accessibly", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(
      new Response(`[${accountJson()}]`, { status: 200 }),
    ));
    render(<AccountsPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Details" }));
    const dialog = screen.getByRole("dialog", { name: "Primary bank" });
    const flipButton = within(dialog).getByRole("button", { name: "Show account details side" });
    expect(within(dialog).getByText("GHS 1,250.50000001")).toBeTruthy();
    expect(within(dialog).queryByText("MASTERCARD")).toBeNull();
    expect(within(dialog).queryByText("BRUCE WAYNE")).toBeNull();

    fireEvent.click(flipButton);
    expect(within(dialog).getByRole("button", { name: "Show account balance side" }).getAttribute("aria-pressed")).toBe("true");
    expect(within(dialog).getByText("Classification")).toBeTruthy();
    expect(within(dialog).getByText("Included")).toBeTruthy();

    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.queryByRole("dialog", { name: "Primary bank" })).toBeNull();
  });
});
