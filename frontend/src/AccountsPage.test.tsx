import { afterEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { AccountsPage } from "./components/AccountsPage";

afterEach(() => {
  cleanup();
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
    fireEvent.change(within(dialog).getByLabelText("Current balance"), { target: { value: "1234567890123456.12345678" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Add account" }));

    expect(await screen.findByText("Account added.")).toBeTruthy();
    expect(screen.getByText("GHS 1,234,567,890,123,456.12345678")).toBeTruthy();
    const body = String(fetchMock.mock.calls[2][1]?.body);
    expect(body).toContain('"currentBalance":1234567890123456.12345678');
    expect(body).not.toContain("tenantId");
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

  it("archives only after confirmation and retains the account history in the server", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(`[${accountJson({ balance: "0" })}]`, { status: 200 }))
      .mockResolvedValueOnce(csrfResponse())
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(new Response("[]", { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    vi.spyOn(window, "confirm").mockReturnValue(true);
    render(<AccountsPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Archive" }));

    expect(await screen.findByRole("heading", { name: "No accounts yet" })).toBeTruthy();
    expect(window.confirm).toHaveBeenCalledOnce();
    expect(String(fetchMock.mock.calls[2][0])).toContain("/api/v1/accounts/account-1");
    expect(fetchMock.mock.calls[2][1]?.method).toBe("DELETE");
  });

  it("prevents archiving an account with a non-zero balance", async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(`[${accountJson()}]`, { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    render(<AccountsPage />);

    const archive = await screen.findByRole("button", { name: "Archive" });
    expect((archive as HTMLButtonElement).disabled).toBe(true);
    expect(fetchMock).toHaveBeenCalledTimes(1);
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
