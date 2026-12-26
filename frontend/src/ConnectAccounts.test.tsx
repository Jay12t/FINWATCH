import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "./App";
import { AccountsPage } from "./components/AccountsPage";
import { ConnectDialog } from "./components/ConnectDialog";

const all = ["READ_ACCOUNTS", "READ_BALANCES", "READ_TRANSACTIONS"];
const institutions = [
  { code: "ecobank-ghana", name: "Ecobank Ghana", kind: "BANK", status: "SANDBOX_AVAILABLE", scopes: [] },
  { code: "gcb-bank", name: "GCB Bank", kind: "BANK", status: "REGISTERED", scopes: [] },
  { code: "mtn-momo", name: "MTN MoMo", kind: "MOBILE_MONEY", status: "REGISTERED", scopes: [] },
];
const working = { code: "test-bank", name: "Test Bank", kind: "BANK", status: "ACTIVE", scopes: all };
const account = {
  id: "account-1", name: "Current account", type: "BANK", accountClass: "ASSET", providerName: "Test Bank",
  accountNumberLast4: "6789", currency: "GHS", currentBalance: 500, status: "ACTIVE", includeInTracking: true,
  createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00",
};

function connection(changes = {}) {
  return {
    id: "c1", institutionCode: "test-bank", institutionName: "Test Bank", status: "ACTIVE", scopes: all,
    permissionEndsAt: "2027-03-01T10:00:00", updateWaiting: false, lastSyncedAt: new Date().toISOString(),
    lastError: null,
    accounts: [{
      id: "l1", name: "Current account", type: "BANK", accountNumberLast4: "6789", currency: "GHS", chosen: true,
      financialAccountId: "account-1", reportedBalance: "520", availableBalance: "480", balanceAsOf: null,
    }],
    ...changes,
  };
}

/** Answers by address, and remembers what was sent. */
function server(answers: Record<string, unknown>) {
  const sent: { route: string; body: unknown }[] = [];
  vi.stubGlobal("fetch", vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const route = `${init?.method ?? "GET"} ${new URL(String(input), "http://localhost").pathname}`;
    if (route.endsWith("/auth/csrf")) return Response.json({ headerName: "X-XSRF-TOKEN", token: "csrf" });
    sent.push({ route, body: init?.body ? JSON.parse(String(init.body)) : undefined });
    const answer = answers[route];
    if (answer instanceof Response) return answer.clone();
    if (answer !== undefined) return Response.json(answer);
    return route === "GET /api/v1/consents/purposes"
      ? Response.json({ policyVersion: "policy-1", purposes: [{ purpose: "FINANCIAL_DATA_ACCESS", lifetimeDays: 90 }] })
      : Response.json([]);
  }));
  return sent;
}

afterEach(async () => {
  cleanup();
  await waitFor(() => expect(window.history.state?.finwatchForm).toBeUndefined());
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  window.history.replaceState(null, "", "/");
});

describe("connecting an institution", () => {
  it("explains connecting while no institution works, and offers other ways", async () => {
    const sent = server({ "GET /api/v1/connections/institutions": institutions });
    render(<AccountsPage />);
    fireEvent.click(await screen.findByRole("button", { name: /Connect a bank or mobile money.*Coming soon/ }));

    expect(await screen.findByText(/You cannot connect one yet/)).toBeTruthy();
    const dialog = within(screen.getByRole("dialog"));
    expect(dialog.getByText(/never ask for your bank password, PIN or one-time code/)).toBeTruthy();
    expect(dialog.getAllByText("Not available yet")).toHaveLength(2);
    expect(dialog.getByText("Testing only")).toBeTruthy();
    expect(dialog.queryByRole("radio")).toBeNull();
    expect(dialog.getByRole("button", { name: "Import a statement" })).toBeTruthy();
    fireEvent.click(dialog.getByRole("button", { name: "Add an account by hand" }));
    expect(await screen.findByLabelText("Starting balance (optional)")).toBeTruthy();
    expect(sent.some((request) => request.route.startsWith("POST"))).toBe(false);
  });

  it("drops the label once one works, and still says which ones do not", async () => {
    server({ "GET /api/v1/connections/institutions": [...institutions, working] });
    render(<AccountsPage />);
    fireEvent.click(screen.getByRole("button", { name: "Connect a bank or mobile money" }));
    const dialog = within(screen.getByRole("dialog"));

    fireEvent.change(await dialog.findByLabelText("Search"), { target: { value: "gcb" } });
    expect(screen.queryByText("Coming soon")).toBeNull();
    expect(dialog.queryByText("MTN MoMo")).toBeNull();
    fireEvent.click(dialog.getByRole("radio", { name: /GCB Bank/ }));
    fireEvent.click(dialog.getByRole("button", { name: "Next" }));
    expect(await dialog.findByText("GCB Bank cannot be connected now.")).toBeTruthy();
    expect(dialog.getByRole("button", { name: "Add it by hand" })).toBeTruthy();
  });

  it("asks for each permission before opening the institution's own page", async () => {
    const sent = server({
      "GET /api/v1/connections/institutions": [...institutions, working],
      "POST /api/v1/connections": { authorizationPage: "https://bank.test/approve" },
    });
    const onLeave = vi.fn();
    render(<ConnectDialog
      institutionCode="test-bank"
      onAddByHand={vi.fn()}
      onClose={vi.fn()}
      onImportStatement={vi.fn()}
      onLeave={onLeave}
    />);

    const details = await screen.findByRole("checkbox", { name: /Account details/ }) as HTMLInputElement;
    expect(details.checked && details.disabled).toBe(true);
    expect(screen.getByText(/never asks for your password, PIN or one-time code/)).toBeTruthy();
    expect(screen.getByText(/ends after 90 days/)).toBeTruthy();
    expect(document.querySelector("input[type=password]")).toBeNull();
    fireEvent.click(screen.getByRole("checkbox", { name: /Transactions/ }));
    fireEvent.click(screen.getByRole("button", { name: "Continue to Test Bank" }));

    await waitFor(() => expect(onLeave).toHaveBeenCalledWith("https://bank.test/approve"));
    expect(sent.at(-1)?.body).toEqual({
      institutionCode: "test-bank", scopes: ["READ_ACCOUNTS", "READ_BALANCES"], policyVersion: "policy-1",
    });
  });

  it("sends the answer once and takes it out of the address", async () => {
    window.history.replaceState(null, "", "/accounts/connected?state=s1&code=secret-code&iss=https%3A%2F%2Fbank.test");
    const sent = server({
      "GET /api/v1/auth/me": {
        id: "u", tenantId: "t", email: "a@b.test", displayName: "Ama", role: "OWNER", countryCode: "GH", defaultCurrency: "GHS",
      },
      "POST /api/v1/connections/authorization": connection(),
    });
    vi.stubGlobal("matchMedia", () => ({ matches: false, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    render(<App />);

    expect(await screen.findByText("Connected. Choose the accounts to follow.")).toBeTruthy();
    expect(window.location.href).not.toContain("secret-code");
    expect(window.location.pathname).toBe("/accounts");
    const answers = sent.filter((request) => request.route === "POST /api/v1/connections/authorization");
    expect(answers.map((request) => request.body))
      .toEqual([{ state: "s1", code: "secret-code", issuer: "https://bank.test" }]);
  });
});

describe("connected institutions", () => {
  it("shows the bank's figures beside the FINWATCH balance and saves the choice of accounts", async () => {
    const second = { ...connection().accounts[0], id: "l2", name: "Savings", chosen: false, financialAccountId: null, reportedBalance: null };
    const sent = server({
      "GET /api/v1/accounts": [account],
      "GET /api/v1/connections": [connection({ accounts: [connection().accounts[0], second] })],
      "PUT /api/v1/connections/c1/accounts": connection(),
    });
    render(<AccountsPage />);

    expect(await screen.findByText(/Test Bank says/)).toBeTruthy();
    expect(await screen.findByText("Available balance")).toBeTruthy();
    // A recent update is not repeated.
    expect(sent.some((request) => request.route.endsWith("/update"))).toBe(false);
    fireEvent.click(screen.getByRole("checkbox", { name: /Savings/ }));
    fireEvent.click(screen.getByRole("button", { name: "Save my choice" }));
    await waitFor(() => expect(sent.find((request) => request.route.startsWith("PUT"))?.body)
      .toEqual({ accountIds: ["l1", "l2"] }));
  });

  it("updates an old connection by itself, once", async () => {
    const old = connection({ lastSyncedAt: "2026-01-01T00:00:00Z", lastError: "UNAVAILABLE" });
    const sent = server({
      "GET /api/v1/accounts": [account],
      "GET /api/v1/connections": [old],
      "POST /api/v1/connections/c1/update": old,
    });
    render(<AccountsPage />);

    expect(await screen.findByText(/not answering/)).toBeTruthy();
    await waitFor(() => expect(screen.getByRole<HTMLButtonElement>("button", { name: "Update now" }).disabled).toBe(false));
    expect(sent.filter((request) => request.route.endsWith("/update"))).toHaveLength(1);
  });

  it("asks to approve again when the permission ended, and disconnects only after confirmation", async () => {
    const sent = server({
      "GET /api/v1/accounts": [account],
      "GET /api/v1/connections": [connection({ status: "NEEDS_RECONNECTING" })],
      "DELETE /api/v1/connections/c1": new Response(null, { status: 204 }),
    });
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValueOnce(true);
    render(<AccountsPage />);

    expect(await screen.findByText("Permission ended")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Approve again" })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Disconnect" }));
    expect(sent.some((request) => request.route.startsWith("DELETE"))).toBe(false);
    fireEvent.click(screen.getByRole("button", { name: "Disconnect" }));
    await waitFor(() => expect(sent.some((request) => request.route === "DELETE /api/v1/connections/c1")).toBe(true));
    expect(confirm).toHaveBeenCalledTimes(2);
  });

  it("shows nothing about connections when they cannot be loaded", async () => {
    server({
      "GET /api/v1/accounts": [account],
      "GET /api/v1/connections": new Response("", { status: 500 }),
    });
    render(<AccountsPage />);
    expect(await screen.findByText("Added by you")).toBeTruthy();
    expect(screen.queryByText("Connected institutions")).toBeNull();
  });
});
