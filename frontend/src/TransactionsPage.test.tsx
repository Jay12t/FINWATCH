import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { TransactionsPage } from "./components/TransactionsPage";
import { localDate } from "./utils/dates";
import { validTransactionAmount } from "./utils/money";

type Handler = (request: { url: URL; init: RequestInit }) => Response | Promise<Response>;

let handlers: Record<string, Handler>;
let requests: { method: string; url: URL; init: RequestInit }[];

const account = {
  id: "account-1", name: "Primary bank", type: "BANK", accountClass: "ASSET", providerName: null,
  currency: "GHS", currentBalance: 100.5, status: "ACTIVE", includeInTracking: true,
  createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00",
};

const expense = {
  id: "transaction-1", type: "EXPENSE", direction: "OUT", description: "Groceries",
  amount: "1234567890123456.12345678", currency: "GHS", accountId: "account-1", accountName: "Primary bank",
  categoryId: "category-1", categoryName: "Food", occurredOn: "2026-03-14", postedAt: "2026-03-14T10:00:00",
  reversalOfTransactionId: null, reversedByTransactionId: null, reversible: true,
};

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status });
}

function history(items: unknown[], totalItems = items.length) {
  return () => json({ items, page: 0, size: 25, totalItems });
}

function sent(method: string, path: string) {
  return requests.filter((request) => request.method === method && request.url.pathname === path);
}

function keyOf(request: { init: RequestInit }) {
  return new Headers(request.init.headers).get("Idempotency-Key");
}

beforeEach(() => {
  requests = [];
  handlers = {
    "GET /api/v1/auth/csrf": () => json({ headerName: "X-XSRF-TOKEN", token: "csrf" }),
    "GET /api/v1/accounts": () => json([account]),
    "GET /api/v1/transaction-categories": () => json([
      { id: "category-1", name: "Food", kind: "EXPENSE" },
      { id: "category-2", name: "Salary", kind: "INCOME" },
    ]),
    "GET /api/v1/transactions": history([]),
  };
  vi.stubGlobal("fetch", vi.fn(async (input: string, init: RequestInit = {}) => {
    const url = new URL(input, "http://localhost");
    const method = init.method ?? "GET";
    requests.push({ method, url, init });
    const handler = handlers[`${method} ${url.pathname}`];
    if (!handler) throw new Error(`Unexpected request: ${method} ${url.pathname}`);
    return handler({ url, init });
  }));
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

async function openForm() {
  fireEvent.click(await screen.findByRole("button", { name: "Add transaction" }));
  return within(screen.getByRole("dialog", { name: "Add a transaction" }));
}

function fill(form: Awaited<ReturnType<typeof openForm>>, amount: string, description = "Lunch") {
  fireEvent.change(form.getByLabelText("Amount (GHS)"), { target: { value: amount } });
  fireEvent.change(form.getByLabelText("Description"), { target: { value: description } });
  fireEvent.change(form.getByLabelText("Date"), { target: { value: "2026-03-14" } });
}

describe("transactions page", () => {
  it("sends people without accounts to the accounts page", async () => {
    handlers["GET /api/v1/accounts"] = () => json([]);
    const openAccounts = vi.fn();
    render(<TransactionsPage onOpenAccounts={openAccounts} />);

    fireEvent.click(await screen.findByRole("button", { name: "Go to accounts" }));

    expect(openAccounts).toHaveBeenCalledOnce();
    expect(screen.queryByRole("button", { name: "Add transaction" })).toBeNull();
  });

  it("opens the form at once for a shortcut, and only that one time", async () => {
    const onStarted = vi.fn();
    render(<TransactionsPage onOpenAccounts={vi.fn()} onStarted={onStarted} startAdding />);
    expect(await screen.findByRole("dialog", { name: "Add a transaction" })).toBeTruthy();
    expect(onStarted).toHaveBeenCalledOnce();
  });

  it("does not open the form when there is no account to use", async () => {
    handlers["GET /api/v1/accounts"] = () => json([]);
    render(<TransactionsPage onOpenAccounts={vi.fn()} startAdding />);
    expect(await screen.findByRole("button", { name: "Go to accounts" })).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("shows exact amounts, direction and details", async () => {
    handlers["GET /api/v1/transactions"] = history([expense]);
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);

    expect(await screen.findByText("−GHS 1,234,567,890,123,456.12345678")).toBeTruthy();
    expect(screen.getByText("14 Mar 2026 · Primary bank · Expense · Food")).toBeTruthy();
  });

  it("records an expense with the exact amount, account currency and an idempotency key", async () => {
    handlers["POST /api/v1/transactions"] = () => json(expense, 201);
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);
    const form = await openForm();
    fill(form, "9999999999999999.00000001");
    fireEvent.change(form.getByLabelText("Category (optional)"), { target: { value: "category-1" } });
    fireEvent.click(form.getByRole("button", { name: "Save transaction" }));

    expect(await screen.findByText("Expense recorded.")).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
    const [request] = sent("POST", "/api/v1/transactions");
    expect(JSON.parse(String(request.init.body))).toEqual({
      type: "EXPENSE", accountId: "account-1", amount: "9999999999999999.00000001", currency: "GHS",
      categoryId: "category-1", description: "Lunch", occurredOn: "2026-03-14",
    });
    expect(keyOf(request)).toMatch(/^[0-9a-f]{32}$/);
    await waitFor(() => expect(sent("GET", "/api/v1/accounts")).toHaveLength(2));
  });

  it("records income and only offers income categories", async () => {
    handlers["POST /api/v1/transactions"] = () => json({ ...expense, type: "INCOME", direction: "IN" }, 201);
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);
    const form = await openForm();
    fireEvent.change(form.getByLabelText("Category (optional)"), { target: { value: "category-1" } });
    fireEvent.click(form.getByLabelText("Income"));
    fill(form, "20");

    expect(form.queryByRole("option", { name: "Food" })).toBeNull();
    expect(form.getByRole("option", { name: "Salary" })).toBeTruthy();
    fireEvent.click(form.getByRole("button", { name: "Save transaction" }));

    expect(await screen.findByText("Income recorded.")).toBeTruthy();
    const body = JSON.parse(String(sent("POST", "/api/v1/transactions")[0].init.body));
    expect(body).toMatchObject({ type: "INCOME", categoryId: null });
  });

  it("retries a failed save with the same key and a new form with a new key", async () => {
    let attempts = 0;
    handlers["POST /api/v1/transactions"] = () => {
      attempts += 1;
      if (attempts === 1) throw new TypeError("network lost");
      return json(expense, 201);
    };
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);
    const form = await openForm();
    fill(form, "5");
    fireEvent.click(form.getByRole("button", { name: "Save transaction" }));
    expect((await form.findByRole("alert")).textContent).toContain("could not be reached");
    fireEvent.click(form.getByRole("button", { name: "Save transaction" }));
    await screen.findByText("Expense recorded.");

    const second = await openForm();
    fill(second, "5");
    fireEvent.click(second.getByRole("button", { name: "Save transaction" }));
    await screen.findByText("Expense recorded.");

    const keys = sent("POST", "/api/v1/transactions").map(keyOf);
    expect(keys).toHaveLength(3);
    expect(keys[0]).toBe(keys[1]);
    expect(keys[2]).not.toBe(keys[0]);
  });

  it("rejects invalid entries before sending anything", async () => {
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);
    const form = await openForm();
    const save = form.getByRole("button", { name: "Save transaction" });

    fill(form, "0");
    fireEvent.click(save);
    expect(form.getByRole("alert").textContent).toContain("above zero");
    fill(form, "5", " ");
    fireEvent.click(save);
    expect(form.getByRole("alert").textContent).toContain("description");
    fill(form, "5");
    fireEvent.change(form.getByLabelText("Date"), { target: { value: "2999-01-01" } });
    fireEvent.click(save);
    expect(form.getByRole("alert").textContent).toContain("future");

    expect(sent("POST", "/api/v1/transactions")).toHaveLength(0);
    for (const amount of ["", "-1", "1e3", "1,000", "0.00", "1.000000001"]) {
      expect(validTransactionAmount(amount)).toBe(false);
    }
  });

  it("creates a category and selects it", async () => {
    handlers["POST /api/v1/transaction-categories"] = () =>
      json({ id: "category-3", name: "Transport", kind: "EXPENSE" }, 201);
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);
    const form = await openForm();
    fireEvent.click(form.getByRole("button", { name: "New category" }));
    fireEvent.change(form.getByLabelText("New expense category"), { target: { value: " Transport " } });
    fireEvent.click(form.getByRole("button", { name: "Add category" }));

    const select = await form.findByLabelText<HTMLSelectElement>("Category (optional)");
    expect(select.value).toBe("category-3");
    expect(JSON.parse(String(sent("POST", "/api/v1/transaction-categories")[0].init.body)))
      .toEqual({ kind: "EXPENSE", name: "Transport" });
  });

  it("removes a category after confirmation", async () => {
    vi.spyOn(window, "confirm").mockReturnValue(true);
    handlers["DELETE /api/v1/transaction-categories/category-1"] = () => new Response(null, { status: 204 });
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);
    const form = await openForm();
    fireEvent.change(form.getByLabelText("Category (optional)"), { target: { value: "category-1" } });
    fireEvent.click(form.getByRole("button", { name: "Remove category" }));

    await waitFor(() => expect(form.queryByRole("option", { name: "Food" })).toBeNull());
  });

  it("reverses only after confirmation and then refreshes the history", async () => {
    handlers["GET /api/v1/transactions"] = history([expense]);
    handlers["POST /api/v1/transactions/transaction-1/reversal"] = () => {
      handlers["GET /api/v1/transactions"] = history([
        { ...expense, reversedByTransactionId: "transaction-2", reversible: false },
      ]);
      return json({ ...expense, id: "transaction-2", type: "REVERSAL" }, 201);
    };
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValue(true);
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);

    fireEvent.click(await screen.findByRole("button", { name: "Reverse Groceries" }));
    expect(sent("POST", "/api/v1/transactions/transaction-1/reversal")).toHaveLength(0);
    fireEvent.click(screen.getByRole("button", { name: "Reverse Groceries" }));

    expect(await screen.findByText("Transaction reversed.")).toBeTruthy();
    expect(await screen.findByText("Reversed")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Reverse Groceries" })).toBeNull();
    expect(confirm).toHaveBeenCalledTimes(2);
    expect(keyOf(sent("POST", "/api/v1/transactions/transaction-1/reversal")[0])).toBeTruthy();
  });

  it("shows why a reversal was refused", async () => {
    vi.spyOn(window, "confirm").mockReturnValue(true);
    handlers["GET /api/v1/transactions"] = history([expense]);
    handlers["POST /api/v1/transactions/transaction-1/reversal"] = () =>
      json({ detail: "This transaction has already been reversed." }, 409);
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);

    fireEvent.click(await screen.findByRole("button", { name: "Reverse Groceries" }));

    expect(await screen.findByText("This transaction has already been reversed.")).toBeTruthy();
  });

  it("filters and pages through the history", async () => {
    handlers["GET /api/v1/transactions"] = history([expense], 60);
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);
    const lastQuery = () => sent("GET", "/api/v1/transactions").at(-1)?.url.searchParams.toString();

    fireEvent.click(await screen.findByRole("button", { name: "Older" }));
    expect(await screen.findByText("Page 2 of 3")).toBeTruthy();
    expect(lastQuery()).toBe("page=1&size=25");
    fireEvent.change(screen.getByLabelText("Account"), { target: { value: "account-1" } });
    fireEvent.change(screen.getByLabelText("Type"), { target: { value: "EXPENSE" } });
    await waitFor(() => expect(lastQuery()).toBe("page=0&size=25&accountId=account-1&type=EXPENSE"));
  });

  it("groups records by day on a phone and keeps every detail and action", async () => {
    vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    vi.spyOn(window, "confirm").mockReturnValue(true);
    handlers["GET /api/v1/transactions"] = history([
      { ...expense, id: "today", description: "Lunch", occurredOn: localDate() },
      { ...expense, id: "today-2", description: "Taxi", occurredOn: localDate(), reversedByTransactionId: "x", reversible: false },
      { ...expense, id: "yesterday", description: "Pay", occurredOn: localDate(-1), type: "INCOME", direction: "IN", categoryName: null },
      expense,
    ]);
    handlers["POST /api/v1/transactions/transaction-1/reversal"] = () => json({ ...expense, id: "r", type: "REVERSAL" }, 201);
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);

    const list = within(await screen.findByRole("group", { name: "Transaction history" }));
    expect(list.getAllByRole("heading").map((heading) => heading.textContent)).toEqual(["Today", "Yesterday", "14 Mar 2026"]);
    expect(within(list.getByRole("region", { name: "Today" })).getAllByRole("listitem")).toHaveLength(2);
    expect(list.getByRole("button", { name: /^Taxi ?Reversed/ })).toBeTruthy();
    expect(list.getByRole("button", { name: /^Pay ?Income ?\+GHS/ })).toBeTruthy();
    expect(list.queryByRole("button", { name: /^Reverse / })).toBeNull();

    const record = list.getByRole("button", { name: /^Groceries ?Food ?−GHS 1,234,567,890,123,456\.12345678/ });
    fireEvent.click(record);
    expect(record.getAttribute("aria-expanded")).toBe("true");
    expect(list.getByText("Primary bank")).toBeTruthy();
    fireEvent.click(list.getByRole("button", { name: "Reverse Groceries" }));
    expect(await screen.findByText("Transaction reversed.")).toBeTruthy();

    fireEvent.click(list.getByRole("button", { name: /^Taxi/ }));
    expect(list.queryByRole("button", { name: /^Reverse / })).toBeNull();

    const types = within(screen.getByRole("group", { name: "Type" }));
    expect(types.getAllByRole("button")).toHaveLength(6);
    fireEvent.click(types.getByRole("button", { name: "Income" }));
    await waitFor(() => expect(sent("GET", "/api/v1/transactions").at(-1)?.url.searchParams.get("type")).toBe("INCOME"));
    expect(types.getAllByRole("button", { pressed: true }).map((chip) => chip.textContent)).toEqual(["Income"]);
    expect(screen.getAllByRole("button", { name: "Add transaction" })).toHaveLength(1);
  });

  it("starts with one account's history when opened from its card", async () => {
    render(<TransactionsPage initialAccountId="account-1" onOpenAccounts={vi.fn()} />);

    expect((await screen.findByLabelText<HTMLSelectElement>("Account")).value).toBe("account-1");
    expect(sent("GET", "/api/v1/transactions")[0].url.searchParams.get("accountId")).toBe("account-1");
  });

  it("offers a retry when loading fails", async () => {
    handlers["GET /api/v1/transactions"] = () => new Response("", { status: 500 });
    render(<TransactionsPage onOpenAccounts={vi.fn()} />);
    const retry = await screen.findByRole("button", { name: "Try again" });
    handlers["GET /api/v1/transactions"] = history([]);

    fireEvent.click(retry);

    expect(await screen.findByText("No transactions yet")).toBeTruthy();
    expect(screen.queryByRole("alert")).toBeNull();
  });
});
