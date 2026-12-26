import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { TransfersPage } from "./components/TransfersPage";
import { localDate } from "./utils/dates";
import { addMoney } from "./utils/money";

type Handler = (url: URL, init: RequestInit) => Response;
let accounts: unknown[];
let history: Handler;
let create: Handler;
let requests: { url: URL; init: RequestInit }[];

const transfer = {
  id: "transfer-1", sourceAccountId: "bank", sourceAccountName: "Main bank", destinationAccountId: "wallet",
  destinationAccountName: "MoMo wallet", amount: "120.5", currency: "GHS", description: "Weekly cash",
  reference: "MM-42", occurredOn: "2026-03-14", postedAt: "2026-03-14T10:00:00",
};

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status });
}

function account(id: string, name: string, currentBalance: number, changes = {}) {
  return {
    id, name, type: "BANK", accountClass: "ASSET", providerName: null, accountNumberLast4: null, currency: "GHS",
    currentBalance, status: "ACTIVE", includeInTracking: true,
    createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00", ...changes,
  };
}

function page(items: unknown[], totalItems = items.length): Handler {
  return (url) => json({ items, page: Number(url.searchParams.get("page")), size: 25, totalItems });
}

beforeEach(() => {
  accounts = [
    account("bank", "Main bank", 500.25),
    account("wallet", "MoMo wallet", 20),
    account("dollars", "Dollar account", 70, { currency: "USD" }),
    account("loan", "Car loan", 900, { accountClass: "LIABILITY" }),
    account("old", "Old account", 5, { status: "INACTIVE" }),
  ];
  history = page([]);
  create = () => json(transfer, 201);
  requests = [];
  vi.stubGlobal("fetch", vi.fn(async (input: string, init: RequestInit = {}) => {
    const url = new URL(input, "http://localhost");
    if (url.pathname === "/api/v1/auth/csrf") return json({ headerName: "X-XSRF-TOKEN", token: "csrf" });
    requests.push({ url, init });
    if (url.pathname === "/api/v1/accounts") return json(accounts);
    if (url.pathname === "/api/v1/transfers") return init.method === "POST" ? create(url, init) : history(url, init);
    if (url.pathname === "/api/v1/transfers/transfer-1") return json(transfer);
    throw new Error(`Unexpected request: ${url.pathname}`);
  }));
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const posts = () => requests.filter(({ init }) => init.method === "POST");
const keyOf = (index: number) => new Headers(posts()[index].init.headers).get("Idempotency-Key");
const options = (label: string) =>
  within(screen.getByLabelText(label)).getAllByRole("option").map((option) => option.textContent);

async function openForm() {
  render(<TransfersPage onOpenAccounts={vi.fn()} />);
  fireEvent.click(await screen.findByRole("button", { name: "New transfer" }));
}

function type(label: string, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
}

async function review(amount: string) {
  type("Amount (GHS)", amount);
  fireEvent.click(screen.getByRole("button", { name: "Review" }));
  return within(await screen.findByRole("dialog", { name: "Check your transfer" }));
}

describe("transfers page", () => {
  it("previews balances, asks for confirmation, then records the transfer", async () => {
    await openForm();
    type("Amount (GHS)", "120.50");
    expect(document.getElementById("transfer-source-balance")?.textContent).toBe("Balance GHS 500.25After GHS 379.75");
    expect(document.getElementById("transfer-destination-balance")?.textContent).toBe("Balance GHS 20.00After GHS 140.50");
    type("Description (optional)", " Weekly cash ");
    type("Reference (optional)", "MM-42");

    const dialog = await review("120.50");
    expect(posts()).toHaveLength(0);
    expect(dialog.getByText("GHS 120.50")).toBeTruthy();
    expect(dialog.getByText("GHS 379.75")).toBeTruthy();
    expect(dialog.getByText(/does not move money at your bank/)).toBeTruthy();

    history = page([transfer]);
    fireEvent.click(dialog.getByRole("button", { name: "Confirm transfer" }));
    expect(await screen.findByText("GHS 120.50 moved from Main bank to MoMo wallet.")).toBeTruthy();
    expect(await screen.findByRole("heading", { name: "Main bank to MoMo wallet" })).toBeTruthy();
    const body = String(posts()[0].init.body);
    expect(JSON.parse(body)).toEqual({
      sourceAccountId: "bank", destinationAccountId: "wallet", amount: "120.50", currency: "GHS",
      description: "Weekly cash", reference: "MM-42", occurredOn: localDate(),
    });
    expect(body).not.toMatch(/tenant|balance/i);
  });

  it("offers only active accounts that hold money, and only matching destinations", async () => {
    accounts.push(account("savings", "Dollar savings", 10, { currency: "USD" }));
    await openForm();

    expect(options("From account")).toEqual([
      "Main bank (GHS)", "MoMo wallet (GHS)", "Dollar account (USD)", "Dollar savings (USD)",
    ]);
    expect(options("To account")).toEqual(["MoMo wallet (GHS)"]);
    type("From account", "dollars");
    expect(options("To account")).toEqual(["Dollar savings (USD)"]);
    expect(screen.getByLabelText("Amount (USD)")).toBeTruthy();
  });

  it("checks the entries before the review step", async () => {
    await openForm();
    for (const [amount, message] of [
      ["", "above zero"], ["0", "above zero"], ["-5", "above zero"], ["500.26", "has only GHS 500.25"],
    ]) {
      type("Amount (GHS)", amount);
      fireEvent.click(screen.getByRole("button", { name: "Review" }));
      expect(screen.getByRole("alert").textContent).toContain(message);
    }
    type("Amount (GHS)", "500.25");
    type("Date", "2999-01-01");
    fireEvent.click(screen.getByRole("button", { name: "Review" }));
    expect(screen.getByRole("alert").textContent).toContain("not in the future");
    expect(posts()).toHaveLength(0);
  });

  it("shows why the server refused, and lets the person go back without losing their entries", async () => {
    create = () => json({ detail: "This account has only GHS 10.00." }, 409);
    await openForm();
    const dialog = await review("50");
    fireEvent.click(dialog.getByRole("button", { name: "Confirm transfer" }));

    expect((await dialog.findByRole("alert")).textContent).toContain("only GHS 10.00");
    fireEvent.click(dialog.getByRole("button", { name: "Back" }));
    expect(screen.getByLabelText<HTMLInputElement>("Amount (GHS)").value).toBe("50");
  });

  it("retries a lost confirmation with the same key and a new transfer with a new key", async () => {
    let attempts = 0;
    create = () => {
      attempts += 1;
      if (attempts === 1) throw new TypeError("network lost");
      return json(transfer, 201);
    };
    await openForm();
    const dialog = await review("5");
    fireEvent.click(dialog.getByRole("button", { name: "Confirm transfer" }));
    expect((await dialog.findByRole("alert")).textContent).toContain("could not be reached");
    fireEvent.click(dialog.getByRole("button", { name: "Confirm transfer" }));
    await screen.findByText(/moved from/);

    fireEvent.click(screen.getByRole("button", { name: "New transfer" }));
    fireEvent.click((await review("5")).getByRole("button", { name: "Confirm transfer" }));
    await waitFor(() => expect(posts()).toHaveLength(3));
    expect(keyOf(0)).toBeTruthy();
    expect(keyOf(1)).toBe(keyOf(0));
    expect(keyOf(2)).not.toBe(keyOf(0));
  });

  it("lists transfers, pages through them and opens the details", async () => {
    history = page([transfer], 30);
    render(<TransfersPage onOpenAccounts={vi.fn()} />);

    expect(await screen.findByText("14 Mar 2026 · Weekly cash · MM-42")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Details of transfer from Main bank to MoMo wallet" }));
    const dialog = within(await screen.findByRole("dialog", { name: "Transfer details" }));
    expect(await dialog.findByText("transfer-1")).toBeTruthy();
    expect(dialog.getByText("GHS 120.50")).toBeTruthy();
    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.queryByRole("dialog")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Older" }));
    expect(await screen.findByText("Page 2 of 2")).toBeTruthy();
    expect(requests.at(-1)?.url.searchParams.get("page")).toBe("1");
  });

  it("on a phone groups transfers by day, swaps the accounts and records the right direction", async () => {
    vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    history = page([{ ...transfer, id: "new", occurredOn: localDate() }, transfer]);
    const onStarted = vi.fn();
    render(<TransfersPage onOpenAccounts={vi.fn()} onStarted={onStarted} startAdding />);

    expect(await screen.findByRole("dialog", { name: "New transfer" })).toBeTruthy();
    expect(onStarted).toHaveBeenCalledOnce();
    type("Amount (GHS)", "5");
    fireEvent.click(screen.getByRole("button", { name: "Swap accounts" }));
    expect(screen.getByLabelText<HTMLSelectElement>("From account").value).toBe("wallet");
    expect(screen.getByLabelText<HTMLSelectElement>("To account").value).toBe("bank");
    expect(document.getElementById("transfer-source-balance")?.textContent).toBe("Balance GHS 20.00After GHS 15.00");
    const check = await review("5");
    fireEvent.click(check.getByRole("button", { name: "Confirm transfer" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(JSON.parse(String(posts()[0].init.body))).toMatchObject({
      sourceAccountId: "wallet", destinationAccountId: "bank", amount: "5",
    });

    const list = within(await screen.findByRole("group", { name: "Transfers" }));
    expect(list.getAllByRole("heading").map((heading) => heading.textContent)).toEqual(["Today", "14 Mar 2026"]);
    fireEvent.click(within(list.getByRole("region", { name: "14 Mar 2026" })).getByRole("button", { name: /Main bank ?to MoMo wallet ?GHS 120.50/ }));
    expect(await screen.findByRole("dialog", { name: "Transfer details" })).toBeTruthy();
    expect(await screen.findByText("MM-42")).toBeTruthy();
  });

  it("does not open the shortcut's form without two matching accounts", async () => {
    accounts = [account("bank", "Main bank", 500.25)];
    render(<TransfersPage onOpenAccounts={vi.fn()} startAdding />);
    expect(await screen.findByText("You need two matching accounts")).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("explains when there is no matching pair of accounts", async () => {
    accounts = accounts.slice(1);
    const onOpenAccounts = vi.fn();
    render(<TransfersPage onOpenAccounts={onOpenAccounts} />);

    expect(await screen.findByText("You need two matching accounts")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "New transfer" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Go to accounts" }));
    expect(onOpenAccounts).toHaveBeenCalled();
  });

  it("shows a loading state, then an error with a retry", async () => {
    history = () => new Response("", { status: 500 });
    render(<TransfersPage onOpenAccounts={vi.fn()} />);
    expect(screen.getByRole("status").textContent).toContain("Loading your transfers");

    const retry = await screen.findByRole("button", { name: "Try again" });
    history = page([]);
    fireEvent.click(retry);
    expect(await screen.findByText("No transfers yet")).toBeTruthy();
  });

  it("adds decimal strings exactly", () => {
    expect(addMoney("1234567890123456.12345678", "-0.00000001")).toBe("1234567890123456.12345677");
    expect(addMoney("0.1", "0.2")).toBe("0.30000000");
    expect(addMoney("5", "-5.5")).toBe("-0.50000000");
    expect(addMoney("-1E+2", "100")).toBe("0.00000000");
  });
});
