import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { SavingsPage } from "./components/SavingsPage";
import { localDate } from "./utils/dates";

type Handler = (request: { url: URL; init: RequestInit }) => Response | Promise<Response>;

let handlers: Record<string, Handler>;
let requests: { method: string; url: URL; init: RequestInit }[];

const goals = "/api/v1/savings-goals";
const account = {
  id: "account-1", name: "Primary bank", type: "BANK", accountClass: "ASSET", providerName: null,
  currency: "GHS", currentBalance: 500, status: "ACTIVE", includeInTracking: true,
  createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00",
};
const goal = {
  id: "goal-1", name: "Laptop", description: "For school", status: "ACTIVE", currency: "GHS",
  targetAmount: "1200", savedAmount: "300.00000001", contributedAmount: "350.00000001", withdrawnAmount: "50",
  remainingAmount: "899.99999999", percentComplete: "25", targetDate: "2027-06-30", daysRemaining: 180,
  suggestedMonthlyContribution: "150", fundingAccountId: "account-1", fundingAccountName: "Primary bank",
  completedAt: null, createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00",
};
const emptyGoal = { ...goal, savedAmount: "0", remainingAmount: "1200", percentComplete: "0" };
const reachedGoal = {
  ...goal, savedAmount: "1200", remainingAmount: "0", percentComplete: "100", suggestedMonthlyContribution: null,
};
const movement = {
  transactionId: "movement-1", kind: "CONTRIBUTION", amount: "350.00000001", currency: "GHS",
  accountId: "account-1", accountName: "Primary bank", occurredOn: "2026-03-14", postedAt: "2026-03-14T10:00:00",
};

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status });
}

function problem(detail: string, status: number) {
  return new Response(JSON.stringify({ detail }), {
    status, headers: { "Content-Type": "application/problem+json" },
  });
}

function sent(method: string, path: string) {
  return requests.filter((request) => request.method === method && request.url.pathname === path);
}

function keyOf(request: { init: RequestInit }) {
  return new Headers(request.init.headers).get("Idempotency-Key");
}

function bodyOf(request: { init: RequestInit }) {
  return JSON.parse(String(request.init.body));
}

function overview(items: unknown[], totals: unknown[] = []) {
  handlers[`GET ${goals}`] = () => json({ goals: items, totals });
}

function details(item: unknown, movements: unknown[] = [], totalItems = movements.length) {
  handlers[`GET ${goals}/goal-1`] = () => json(item);
  handlers[`GET ${goals}/goal-1/movements`] = () => json({ items: movements, page: 0, size: 25, totalItems });
}

function show(goalId = "") {
  const props = { onOpenGoal: vi.fn(), onOpenAccounts: vi.fn() };
  render(<SavingsPage goalId={goalId} {...props} />);
  return props;
}

async function openDialog(button: string, title: string) {
  fireEvent.click(await screen.findByRole("button", { name: button }));
  return within(screen.getByRole("dialog", { name: title }));
}

beforeEach(() => {
  requests = [];
  handlers = {
    "GET /api/v1/auth/csrf": () => json({ headerName: "X-XSRF-TOKEN", token: "csrf" }),
    "GET /api/v1/accounts": () => json([account]),
  };
  overview([]);
  details(goal);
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

describe("savings overview", () => {
  it("shows an empty state without invented figures", async () => {
    show();
    expect(await screen.findByText("No savings goals yet")).toBeTruthy();
    expect(screen.queryByText(/GHS/)).toBeNull();
  });

  it("asks for an account that holds money first", async () => {
    handlers["GET /api/v1/accounts"] = () => json([
      { ...account, accountClass: "LIABILITY" }, { ...account, id: "account-2", status: "INACTIVE" },
    ]);
    const { onOpenAccounts } = show();
    fireEvent.click(await screen.findByRole("button", { name: "Go to accounts" }));
    expect(onOpenAccounts).toHaveBeenCalledOnce();
  });

  it("groups goals by status with exact totals and progress", async () => {
    overview([
      goal,
      { ...goal, id: "goal-2", name: "Trip", status: "PAUSED" },
      { ...reachedGoal, id: "goal-3", name: "Phone", status: "COMPLETED", completedAt: "2026-02-01T00:00:00" },
      { ...emptyGoal, id: "goal-4", name: "Boat", status: "CANCELLED" },
    ], [{ currency: "GHS", savedAmount: "1800.00000002", remainingAmount: "1799.99999998" }]);
    const { onOpenGoal } = show();

    const active = within(await screen.findByRole("region", { name: "Active goals" }));
    expect(active.getByText("Laptop")).toBeTruthy();
    expect(active.getByText("Paused")).toBeTruthy();
    expect(within(screen.getByRole("region", { name: "Completed goals" })).getByText("Phone")).toBeTruthy();
    expect(within(screen.getByRole("region", { name: "Cancelled goals" })).getByText("Boat")).toBeTruthy();
    expect(screen.getByText("GHS 1,800.00000002")).toBeTruthy();
    expect(screen.getByRole("progressbar", { name: "Laptop progress" }).getAttribute("aria-valuenow")).toBe("25");
    fireEvent.click(screen.getByRole("button", { name: "Open Laptop" }));
    expect(onOpenGoal).toHaveBeenCalledWith("goal-1");
  });

  it("reports a failed load and retries", async () => {
    handlers[`GET ${goals}`] = () => problem("Service unavailable.", 503);
    show();
    expect((await screen.findByRole("alert")).textContent).toContain("Service unavailable.");
    overview([]);
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText("No savings goals yet")).toBeTruthy();
  });

  it("checks the form before sending, then creates the goal once and opens it", async () => {
    handlers[`POST ${goals}`] = () => problem("Try later.", 503);
    const { onOpenGoal } = show();
    const form = await openDialog("Create your first goal", "Create a savings goal");
    const submit = () => fireEvent.click(form.getByRole("button", { name: "Create goal" }));
    const type = (label: string, value: string) =>
      fireEvent.change(form.getByLabelText(label), { target: { value } });

    submit();
    expect(form.getByRole("alert").textContent).toBe("Enter a goal name.");
    type("Goal name", " Laptop ");
    for (const amount of ["", "0", "-5", "1e3", "1.123456789"]) {
      type("Target amount (GHS)", amount);
      submit();
      expect(form.getByRole("alert").textContent).toContain("Enter a target above zero");
    }
    type("Target amount (GHS)", "9999999999999999.00000001");
    type("Target date", localDate());
    submit();
    expect(form.getByRole("alert").textContent).toBe("Choose a target date in the future.");
    expect(sent("POST", goals)).toHaveLength(0);

    const targetDate = localDate(40);
    type("Target date", targetDate);
    submit();
    expect(await form.findByText("Try later.")).toBeTruthy();
    handlers[`POST ${goals}`] = () => json(goal, 201);
    submit();
    await waitFor(() => expect(onOpenGoal).toHaveBeenCalledWith("goal-1"));

    const [first, second] = sent("POST", goals);
    expect(bodyOf(second)).toEqual({
      name: "Laptop", description: null, targetAmount: "9999999999999999.00000001", targetDate,
      fundingAccountId: "account-1", currency: "GHS",
    });
    expect(keyOf(first)).toMatch(/^[0-9a-f]{32}$/);
    expect(keyOf(second)).toBe(keyOf(first));
  });
});

describe("savings goal details", () => {
  it("shows every figure and the history", async () => {
    details(goal, [movement, { ...movement, transactionId: "movement-2", kind: "WITHDRAWAL", amount: "50" }]);
    const { onOpenGoal } = show("goal-1");

    expect(await screen.findByText("GHS 300.00000001")).toBeTruthy();
    for (const text of ["GHS 1,200.00", "GHS 899.99999999", "30 Jun 2027", "180 days left", "GHS 150.00",
      "+GHS 350.00000001", "−GHS 50.00", "14 Mar 2026 · From Primary bank", "14 Mar 2026 · To Primary bank"]) {
      expect(screen.getByText(text)).toBeTruthy();
    }
    fireEvent.click(screen.getByRole("button", { name: "All goals" }));
    expect(onOpenGoal).toHaveBeenCalledWith("");
  });

  it("adds money with one key even when the first attempt fails", async () => {
    const path = `${goals}/goal-1/contributions`;
    handlers[`POST ${path}`] = () => problem("This account has only GHS 500.00.", 409);
    show("goal-1");
    const form = await openDialog("Add money", "Add money to this goal");
    fireEvent.change(form.getByLabelText("Date"), { target: { value: localDate(1) } });
    fireEvent.change(form.getByLabelText("Amount (GHS)"), { target: { value: "0.00000001" } });
    fireEvent.click(form.getByRole("button", { name: "Add money" }));
    expect(form.getByRole("alert").textContent).toBe("Choose a date that is not in the future.");
    expect(sent("POST", path)).toHaveLength(0);

    fireEvent.change(form.getByLabelText("Date"), { target: { value: "2026-03-14" } });
    fireEvent.click(form.getByRole("button", { name: "Add money" }));
    expect(await form.findByText("This account has only GHS 500.00.")).toBeTruthy();
    handlers[`POST ${path}`] = () => json(goal, 201);
    fireEvent.click(form.getByRole("button", { name: "Add money" }));

    expect(await screen.findByText("Money added to your goal.")).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
    const [first, second] = sent("POST", path);
    expect(bodyOf(second)).toEqual({
      accountId: "account-1", amount: "0.00000001", currency: "GHS", occurredOn: "2026-03-14",
    });
    expect(keyOf(second)).toBe(keyOf(first));
    await waitFor(() => expect(sent("GET", `${goals}/goal-1`)).toHaveLength(2));
  });

  it("withdraws only to accounts in the goal's currency", async () => {
    handlers["GET /api/v1/accounts"] = () => json([
      account, { ...account, id: "account-2", name: "Dollar account", currency: "USD" },
    ]);
    handlers[`POST ${goals}/goal-1/withdrawals`] = () => json(goal, 201);
    show("goal-1");
    const form = await openDialog("Withdraw", "Withdraw from this goal");
    expect(form.queryByRole("option", { name: /Dollar account/ })).toBeNull();
    fireEvent.change(form.getByLabelText("Amount (GHS)"), { target: { value: "20" } });
    fireEvent.click(form.getByRole("button", { name: "Withdraw" }));

    expect(await screen.findByText("Money withdrawn.")).toBeTruthy();
    expect(sent("POST", `${goals}/goal-1/withdrawals`)).toHaveLength(1);
  });

  it("edits a goal", async () => {
    handlers[`PUT ${goals}/goal-1`] = () => json(goal);
    show("goal-1");
    const form = await openDialog("Edit", "Edit goal");
    fireEvent.change(form.getByLabelText("Goal name"), { target: { value: "New laptop" } });
    fireEvent.click(form.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByText("Goal updated.")).toBeTruthy();
    expect(bodyOf(sent("PUT", `${goals}/goal-1`)[0])).toEqual({
      name: "New laptop", description: "For school", targetAmount: "1200", targetDate: "2027-06-30",
      fundingAccountId: "account-1",
    });
  });

  it("only cancels an empty goal, after confirmation", async () => {
    show("goal-1");
    expect((await screen.findByRole("button", { name: "Cancel goal" }) as HTMLButtonElement).disabled).toBe(true);
    cleanup();

    details(emptyGoal);
    handlers[`PATCH ${goals}/goal-1/status`] = () => json({ ...emptyGoal, status: "CANCELLED" });
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValueOnce(true);
    show("goal-1");
    const cancel = await screen.findByRole("button", { name: "Cancel goal" });
    fireEvent.click(cancel);
    expect(sent("PATCH", `${goals}/goal-1/status`)).toHaveLength(0);
    fireEvent.click(cancel);
    expect(await screen.findByText("Goal cancelled.")).toBeTruthy();
    expect(confirm).toHaveBeenCalledTimes(2);
    expect(bodyOf(sent("PATCH", `${goals}/goal-1/status`)[0])).toEqual({ status: "CANCELLED" });
  });

  it("offers completion once the target is reached and shows a refused change", async () => {
    details(reachedGoal);
    handlers[`PATCH ${goals}/goal-1/status`] = () => problem("Reach the target amount first.", 409);
    show("goal-1");
    fireEvent.click(await screen.findByRole("button", { name: "Mark complete" }));
    expect(await screen.findByText("Reach the target amount first.")).toBeTruthy();
  });

  it("limits actions to those the status allows", async () => {
    details({ ...reachedGoal, status: "COMPLETED", completedAt: "2026-02-01T00:00:00" });
    show("goal-1");
    expect(await screen.findByRole("button", { name: "Reopen" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Withdraw" })).toBeTruthy();
    for (const name of ["Add money", "Edit", "Pause", "Cancel goal"]) {
      expect(screen.queryByRole("button", { name })).toBeNull();
    }
    cleanup();
    details({ ...emptyGoal, status: "CANCELLED" });
    show("goal-1");
    expect(await screen.findByText("Cancelled")).toBeTruthy();
    expect(screen.queryByRole("button", { name: /Add money|Withdraw|Edit|Resume|Reopen/ })).toBeNull();
  });

  it("explains a goal that cannot be found", async () => {
    handlers[`GET ${goals}/goal-1`] = () => problem("Savings goal not found.", 404);
    show("goal-1");
    expect((await screen.findByRole("alert")).textContent).toContain("Savings goal not found.");
    expect(screen.getByRole("button", { name: "All goals" })).toBeTruthy();
  });
});

describe("savings on a phone", () => {
  beforeEach(() => {
    vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
  });

  it("moves money from the list without opening the goal, then shows the new state", async () => {
    overview([goal, { ...goal, id: "goal-2", name: "Trip", currency: "USD" },
      { ...emptyGoal, id: "goal-3", name: "Boat", status: "PAUSED" },
      { ...reachedGoal, id: "goal-4", name: "Phone" }]);
    handlers[`POST ${goals}/goal-1/withdrawals`] = () => json(goal, 201);
    const { onOpenGoal } = show();

    expect((await screen.findByRole("progressbar", { name: "Laptop progress" })).getAttribute("aria-valuenow")).toBe("25");
    expect(screen.getByRole<HTMLButtonElement>("button", { name: "Add money to Trip" }).disabled).toBe(true);
    expect(screen.queryByRole("button", { name: /Boat/ })?.getAttribute("aria-label")).toBe("Open Boat");
    expect(screen.queryByRole("button", { name: "Add money to Phone" })).toBeNull();
    expect(screen.getByText("Target reached")).toBeTruthy();

    const form = await openDialog("Withdraw from Laptop", "Withdraw from this goal");
    fireEvent.change(form.getByLabelText("Amount (GHS)"), { target: { value: "20" } });
    fireEvent.click(form.getByRole("button", { name: "Withdraw" }));
    expect(await screen.findByText("Money withdrawn from Laptop.")).toBeTruthy();
    expect(bodyOf(sent("POST", `${goals}/goal-1/withdrawals`)[0])).toMatchObject({ amount: "20", accountId: "account-1" });
    await waitFor(() => expect(sent("GET", goals)).toHaveLength(2));
    expect(onOpenGoal).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Open Laptop" }));
    expect(onOpenGoal).toHaveBeenCalledWith("goal-1");
  });

  it("shows the goal's ring, round actions and history by day", async () => {
    details(goal, [{ ...movement, occurredOn: localDate() }, { ...movement, transactionId: "movement-2", kind: "WITHDRAWAL", amount: "50" }]);
    show("goal-1");
    const actions = within(await screen.findByRole("group", { name: "Goal actions" }));
    expect(actions.getAllByRole("button").map((button) => button.textContent)).toEqual(["Add money", "Withdraw", "Edit", "Pause"]);
    expect(screen.getAllByRole("button", { name: "Edit" })).toHaveLength(1);
    expect(screen.getByRole<HTMLButtonElement>("button", { name: "Cancel goal" }).disabled).toBe(true);
    expect(within(screen.getByRole("region", { name: "Today" })).getByText("+GHS 350.00000001")).toBeTruthy();
    expect(within(screen.getByRole("region", { name: "14 Mar 2026" })).getByText("−GHS 50.00")).toBeTruthy();
    fireEvent.click(actions.getByRole("button", { name: "Add money" }));
    expect(screen.getByRole("dialog", { name: "Add money to this goal" })).toBeTruthy();
  });
});
