import { afterEach, describe, expect, it, vi } from "vitest";
import { createAccount, listAccounts, type CreateAccountInput } from "./api/accountApi";
import { ApiError } from "./api/client";
import { formatMoney, isZeroMoney, validOpeningBalance } from "./utils/money";

afterEach(() => {
  vi.unstubAllGlobals();
});

const createInput: CreateAccountInput = {
  name: "Primary bank",
  type: "BANK",
  accountClass: "ASSET",
  providerName: "",
  accountNumberLast4: "0427",
  currency: "GHS",
  currentBalance: "1234567890123456.12345678",
  includeInTracking: true,
};

const accountResponse = (balance: string) => `{
  "id":"account-1",
  "name":"Primary bank",
  "type":"BANK",
  "accountClass":"ASSET",
  "providerName":null,
  "currency":"GHS",
  "currentBalance":${balance},
  "status":"ACTIVE",
  "includeInTracking":true,
  "createdAt":"2026-01-01T00:00:00Z",
  "updatedAt":"2026-01-01T00:00:00Z"
}`;

describe("account API and precise money handling", () => {
  it("sends a decimal balance without JavaScript number conversion or client tenant IDs", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response(accountResponse("1234567890123456.12345678"), { status: 201 }));
    vi.stubGlobal("fetch", fetchMock);

    const result = await createAccount(createInput);

    expect(result.currentBalance).toBe("1234567890123456.12345678");
    const requestBody = String(fetchMock.mock.calls[1][1]?.body);
    expect(requestBody).toContain('"currentBalance":1234567890123456.12345678');
    expect(requestBody).not.toContain("tenantId");
    expect(requestBody).toContain('"providerName":null');
  });

  it("preserves exponent-form numeric balances from JSON responses", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(
      `[${accountResponse("-1.25e-6")}]`,
      { status: 200 },
    )));

    const accounts = await listAccounts();
    expect(accounts[0].currentBalance).toBe("-1.25e-6");
    expect(formatMoney(accounts[0].currentBalance, "GHS")).toBe("GHS −0.00000125");
  });

  it("rejects malformed or out-of-range server account records", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(
      accountResponse("1.00").replace('"type":"BANK"', '"type":"UNKNOWN"'),
      { status: 200 },
    )));

    await expect(listAccounts()).rejects.toBeInstanceOf(ApiError);
  });

  it("validates decimal inputs without converting them to floating point", () => {
    expect(validOpeningBalance("-1234567890123456.12345678")).toBe(true);
    expect(validOpeningBalance("1.123456789")).toBe(false);
    expect(validOpeningBalance("1e3")).toBe(false);
    expect(isZeroMoney("-0.00000000")).toBe(true);
    expect(formatMoney("9007199254740993.00000001", "USD")).toBe("USD 9,007,199,254,740,993.00000001");
  });
});
