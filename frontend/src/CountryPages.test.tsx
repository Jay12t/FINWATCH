import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "./App";

const countries = [
  { code: "AQ", alpha3Code: "ATA", name: "Antarctica", diallingCode: "+672", currencyCode: null },
  { code: "GH", alpha3Code: "GHA", name: "Ghana", diallingCode: "+233", currencyCode: "GHS" },
  { code: "NG", alpha3Code: "NGA", name: "Nigeria", diallingCode: "+234", currencyCode: "NGN" },
];
let savedCountry: string | null;
let countryListFails: boolean;
let saveFails: boolean;
let saved: unknown[];

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status });
}

beforeEach(() => {
  savedCountry = null;
  countryListFails = false;
  saveFails = false;
  saved = [];
  window.localStorage.clear();
  Object.defineProperty(window, "matchMedia", {
    configurable: true,
    value: () => ({ matches: false, addEventListener: vi.fn(), removeEventListener: vi.fn() }),
  });
  vi.stubGlobal("fetch", vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const path = new URL(String(input), "http://localhost").pathname;
    if (path === "/api/v1/auth/me") {
      return json({
        id: "user-1", tenantId: "tenant-1", email: "person@example.test", displayName: "Test User", role: "OWNER",
        countryCode: savedCountry,
        defaultCurrency: countries.find((country) => country.code === savedCountry)?.currencyCode ?? null,
      });
    }
    if (path === "/api/v1/auth/csrf") return json({ headerName: "X-XSRF-TOKEN", token: "csrf" });
    if (path === "/api/v1/auth/logout") return new Response(null, { status: 204 });
    if (path === "/api/v1/countries") return countryListFails ? new Response("", { status: 500 }) : json(countries);
    if (path.startsWith("/api/v1/countries/")) {
      return json({
        country: countries.find((country) => path.endsWith(country.code)),
        identityVerification: "UNAVAILABLE",
        accountConnections: "UNAVAILABLE",
      });
    }
    if (path === "/api/v1/onboarding/profile") {
      if (saveFails) return json({ detail: "Choose your country from the list." }, 400);
      const body = JSON.parse(String(init?.body)) as { countryCode: string };
      saved.push(body);
      savedCountry = body.countryCode;
      return new Response(null, { status: 204 });
    }
    if (path === "/api/v1/onboarding") {
      return json({
        countryCode: savedCountry, profileComplete: savedCountry !== null,
        identityVerificationStatus: "NOT_STARTED", securityQuestionConfigured: false,
      });
    }
    if (path === "/api/v1/accounts") return json([]);
    return new Response(null, { status: 404 });
  }));
});

afterEach(() => {
  cleanup();
  window.localStorage.clear();
  window.history.replaceState(null, "", "/");
  vi.unstubAllGlobals();
});

async function choose(name: string) {
  const option = await screen.findByRole<HTMLOptionElement>("option", { name });
  fireEvent.change(screen.getByLabelText("Country of residence"), { target: { value: option.value } });
}

describe("country selection", () => {
  it("asks an existing user without a country for one, whichever page they open", async () => {
    window.history.replaceState(null, "", "/accounts");
    render(<App />);

    expect(await screen.findByRole("heading", { name: "Where do you live?" })).toBeTruthy();
    expect(window.location.pathname).toBe("/onboarding");
    expect(screen.queryByRole("button", { name: "Skip for now" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Save and continue" }));
    expect(screen.getByRole("alert").textContent).toContain("Select your country");
    expect(saved).toEqual([]);
  });

  it("saves the country, then explains that verification is unavailable there", async () => {
    render(<App />);
    await choose("Ghana");
    expect(screen.getByText(/Dialling code \+233 · Usual currency: .*GHS/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Save and continue" }));

    expect(await screen.findByText(/currently unavailable in Ghana/)).toBeTruthy();
    expect(screen.getByText(/Connecting a bank or mobile money account is also unavailable/)).toBeTruthy();
    expect(saved).toEqual([{ countryCode: "GH" }]);
    fireEvent.click(screen.getByRole("button", { name: "Continue" }));
    fireEvent.click(screen.getByRole("button", { name: "Skip for now" }));
    fireEvent.click(screen.getByRole("button", { name: "Continue to FINWATCH" }));
    expect(await screen.findByRole("heading", { name: "Overview", level: 1 })).toBeTruthy();
  });

  it("keeps the user on the country step when saving fails", async () => {
    saveFails = true;
    render(<App />);
    await choose("Ghana");
    fireEvent.click(screen.getByRole("button", { name: "Save and continue" }));

    expect((await screen.findByRole("alert")).textContent).toContain("Choose your country from the list.");
    expect(screen.getByRole("heading", { name: "Where do you live?" })).toBeTruthy();
  });

  it("offers a retry when the country list cannot be loaded, and a way to sign out", async () => {
    countryListFails = true;
    render(<App />);
    const retry = await screen.findByRole("button", { name: "Try again" });
    countryListFails = false;
    fireEvent.click(retry);
    expect(await screen.findByRole("option", { name: "Nigeria" })).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Sign out" }));
    expect(await screen.findByRole("heading", { name: "Welcome back" })).toBeTruthy();
  });

  it("changes the country in settings", async () => {
    savedCountry = "GH";
    window.history.replaceState(null, "", "/settings");
    render(<App />);
    const panel = within(await screen.findByRole("region", { name: "Country" }));
    await waitFor(() => expect(panel.getByLabelText<HTMLSelectElement>("Country of residence").value).toBe("GH"));
    expect(panel.queryByRole("button", { name: "Save country" })).toBeNull();

    await choose("Nigeria");
    fireEvent.click(panel.getByRole("button", { name: "Save country" }));

    expect(await panel.findByText("Country updated.")).toBeTruthy();
    expect(saved).toEqual([{ countryCode: "NG" }]);
  });

  it("suggests the country's currency for a new account and nothing where there is none", async () => {
    savedCountry = "GH";
    window.history.replaceState(null, "", "/accounts");
    const { unmount } = render(<App />);
    fireEvent.click(await screen.findByRole("button", { name: "Add your first account" }));
    expect(screen.getByLabelText<HTMLInputElement>("Currency code").value).toBe("GHS");
    unmount();

    savedCountry = "AQ";
    render(<App />);
    fireEvent.click(await screen.findByRole("button", { name: "Add your first account" }));
    expect(screen.getByLabelText<HTMLInputElement>("Currency code").value).toBe("");
  });
});
