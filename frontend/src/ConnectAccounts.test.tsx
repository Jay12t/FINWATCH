import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "./App";
import { AccountsPage } from "./components/AccountsPage";
import { ConnectDialog } from "./components/ConnectDialog";
import { ReviewPage } from "./components/ReviewPage";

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
      finwatchBalance: "500", setAside: "15", difference: "5", reconciliation: "DIFFERENT", waitingForReview: 0,
    }],
    ...changes,
  };
}

const side = { accountId: "account-1", occurredOn: "2026-12-20", description: "Shop" };
const duplicate = {
  ...side, id: "r1", reason: "POSSIBLE_DUPLICATE", amount: "-30", currency: "GHS", otherLine: null,
  record: { ...side, id: "t1", amount: "-30", occurredOn: "2026-12-19", description: "Typed" },
};
const transfer = [
  { ...side, id: "out", reason: "POSSIBLE_TRANSFER", amount: "-200", currency: "GHS", record: null, otherLine: { ...side, id: "in", amount: "200" } },
  { ...side, id: "in", reason: "POSSIBLE_TRANSFER", amount: "200", currency: "GHS", record: null, otherLine: { ...side, id: "out", amount: "-200" } },
];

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

  it("lets the person choose a bank in another country", async () => {
    const sent = server({
      "GET /api/v1/connections/countries": [
        { code: "GH", name: "Ghana", institutions: 3, connectable: 0 },
        { code: "KE", name: "Kenya", institutions: 1, connectable: 1 },
      ],
      "GET /api/v1/connections/institutions": [{ ...working, providerName: "Reader Ltd" }],
      "POST /api/v1/connections": { authorizationPage: "https://bank.test/approve", window: null },
    });
    const onLeave = vi.fn();
    render(<ConnectDialog
      countryCode="GH" onAddByHand={vi.fn()} onClose={vi.fn()} onImportStatement={vi.fn()} onLeave={onLeave}
    />);
    const country = await screen.findByLabelText<HTMLSelectElement>("Country of the bank");
    expect(country.value).toBe("GH");
    fireEvent.change(country, { target: { value: "KE" } });
    fireEvent.click(await screen.findByRole("radio", { name: /Test Bank/ }));
    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByText(/Reader Ltd reads the data from Test Bank/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Continue to Test Bank" }));
    await waitFor(() => expect(onLeave).toHaveBeenCalled());
    expect(sent.at(-1)?.body).toMatchObject({ countryCode: "KE", institutionCode: "test-bank" });
  });

  it("does not leave FINWATCH when a provider has no page of the bank", async () => {
    server({
      "GET /api/v1/connections/institutions": [working],
      "POST /api/v1/connections": { authorizationPage: null, window: { publicKey: "x" } },
    });
    const onLeave = vi.fn();
    render(<ConnectDialog
      institutionCode="test-bank" onAddByHand={vi.fn()} onClose={vi.fn()} onImportStatement={vi.fn()} onLeave={onLeave}
    />);
    fireEvent.click(await screen.findByRole("button", { name: "Continue to Test Bank" }));
    expect(await screen.findByText(/cannot open this institution/)).toBeTruthy();
    expect(onLeave).not.toHaveBeenCalled();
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
      "GET /api/v1/connections": [connection()],
    });
    vi.stubGlobal("matchMedia", () => ({ matches: false, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    render(<App />);

    expect(await screen.findByText("Connected.")).toBeTruthy();
    // The choice of accounts opens by itself.
    expect(await screen.findByRole("dialog", { name: /Which Test Bank accounts/ })).toBeTruthy();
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
    expect(screen.getByText("Balances differ")).toBeTruthy();
    expect(screen.getByText("GHS 15.00")).toBeTruthy();
    expect(screen.getByText("GHS 5.00")).toBeTruthy();
    expect(screen.queryByText("Savings")).toBeNull();
    expect(await screen.findByText("Available balance")).toBeTruthy();
    // A recent update is not repeated.
    expect(sent.some((request) => request.route.endsWith("/update"))).toBe(false);
    fireEvent.click(screen.getByRole("button", { name: "Choose accounts" }));
    fireEvent.click(screen.getByRole("checkbox", { name: /Savings/ }));
    // An account that already follows one cannot be joined to another.
    expect(screen.queryByLabelText(/Do you already keep/)).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Follow these accounts" }));
    await waitFor(() => expect(sent.find((request) => request.route.startsWith("PUT"))?.body)
      .toEqual({ accountIds: ["l1", "l2"], joinTo: {} }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  });

  it("suggests joining the account the person already keeps, and lets them say no", async () => {
    const reported = { ...connection().accounts[0], chosen: false, financialAccountId: null };
    const sent = server({
      "GET /api/v1/accounts": [
        account,
        { ...account, id: "dollars", name: "Dollars", currency: "USD" },
        { ...account, id: "cash", name: "Cash", type: "CASH_WALLET", accountNumberLast4: null },
        { ...account, id: "other", name: "Other bank", accountNumberLast4: "1111" },
      ],
      "GET /api/v1/connections": [connection({
        accounts: [reported, { ...reported, id: "l2", name: "Second", accountNumberLast4: "2222" }],
      })],
      "PUT /api/v1/connections/c1/accounts": connection(),
    });
    render(<AccountsPage />);
    expect(await screen.findByText(/nothing is read/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Choose accounts" }));

    fireEvent.click(await screen.findByRole("checkbox", { name: /Current account/ }));
    const first = screen.getByLabelText<HTMLSelectElement>("Do you already keep Current account in FINWATCH?");
    expect(first.value).toBe("account-1");
    expect(screen.getByText(/last 4 digits are the same/)).toBeTruthy();
    expect([...first.options].map((option) => option.value)).toEqual(["", "account-1", "other"]);

    fireEvent.click(screen.getByRole("checkbox", { name: /Second/ }));
    const second = screen.getByLabelText<HTMLSelectElement>("Do you already keep Second in FINWATCH?");
    expect(second.value).toBe("");
    fireEvent.change(second, { target: { value: "account-1" } });
    fireEvent.click(screen.getByRole("button", { name: "Follow these accounts" }));
    expect(await screen.findByText(/cannot join the same/)).toBeTruthy();
    expect(sent.some((request) => request.route.startsWith("PUT"))).toBe(false);

    fireEvent.change(second, { target: { value: "" } });
    fireEvent.click(screen.getByRole("button", { name: "Follow these accounts" }));
    await waitFor(() => expect(sent.find((request) => request.route.startsWith("PUT"))?.body)
      .toEqual({ accountIds: ["l1", "l2"], joinTo: { l1: "account-1" } }));
  });

  it("says how many payments wait and opens them", async () => {
    server({
      "GET /api/v1/accounts": [account],
      "GET /api/v1/connections": [connection()],
      "GET /api/v1/connections/review": [duplicate, ...transfer],
    });
    const onOpenReview = vi.fn();
    render(<AccountsPage onOpenReview={onOpenReview} />);
    // The two sides of one move are one question.
    expect(await screen.findByText("2 payments need your answer.")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Review" }));
    expect(onOpenReview).toHaveBeenCalled();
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

describe("payments to review", () => {
  it("shows both payments, sends the answer and asks again for what is left", async () => {
    const answers: Record<string, unknown> = {
      "GET /api/v1/accounts": [account],
      "GET /api/v1/connections/review": [duplicate, ...transfer],
      "POST /api/v1/connections/review/r1": new Response(null, { status: 204 }),
    };
    const sent = server(answers);
    render(<ReviewPage onBack={vi.fn()} />);

    const card = within(await screen.findByRole("article", { name: "Is this the same payment?" }));
    expect(card.getAllByText("GHS −30.00")).toHaveLength(2);
    expect(card.getByText("20 Dec 2026 · Current account")).toBeTruthy();
    expect(card.getByText("19 Dec 2026 · Current account")).toBeTruthy();
    expect(screen.getAllByRole("article")).toHaveLength(2);
    // Leaving out one half of a move would leave the other half as income.
    const move = within(screen.getByRole("article", { name: /move this money/ }));
    expect(move.queryByRole("button", { name: "Leave it out" })).toBeNull();

    answers["GET /api/v1/connections/review"] = [];
    fireEvent.click(card.getByRole("button", { name: "Yes, the same" }));
    expect(await screen.findByText("Nothing to review")).toBeTruthy();
    expect(screen.getByText("Your answer was saved.")).toBeTruthy();
    expect(sent.find((request) => request.route.startsWith("POST"))?.body).toEqual({ decision: "CONFIRM" });
  });

  it("keeps the question and says why when an answer is refused", async () => {
    server({
      "GET /api/v1/connections/review": [{ ...duplicate, reason: "CHANGED" }],
      "POST /api/v1/connections/review/r1": Response.json({ detail: "Your records have changed since. Look again." }, { status: 409 }),
    });
    render(<ReviewPage onBack={vi.fn()} />);
    fireEvent.click(await screen.findByRole("button", { name: "Use the bank’s version" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Your records have changed since");
    expect(screen.getByRole("article")).toBeTruthy();
    expect(screen.queryByText("Your answer was saved.")).toBeNull();
  });

  it("asks one at a time on a phone", async () => {
    vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    server({ "GET /api/v1/connections/review": [duplicate, { ...duplicate, id: "r2", reason: "WITHDRAWN" }] });
    render(<ReviewPage onBack={vi.fn()} />);
    expect(await screen.findByText("1 of 2")).toBeTruthy();
    expect(screen.getAllByRole("article")).toHaveLength(1);
    fireEvent.click(screen.getByRole("button", { name: /Decide later/ }));
    expect(screen.getByRole("article", { name: "The bank no longer shows this payment" })).toBeTruthy();
    expect(screen.getByText("2 of 2")).toBeTruthy();
  });
});
