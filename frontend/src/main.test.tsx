import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "./App";

const sessionUser = {
  id: "user-1",
  tenantId: "tenant-1",
  email: "person@example.test",
  displayName: "Test User",
  role: "USER",
  countryCode: "GH",
  defaultCurrency: "GHS",
};
let fetchMock: ReturnType<typeof vi.fn>;

async function renderApp() {
  render(<App />);
  await screen.findByRole("heading", { name: "Overview", level: 1 });
}

function mockSystemTheme(initialDark: boolean) {
  let isDark = initialDark;
  const listeners = new Set<(event: MediaQueryListEvent) => void>();
  const mediaQuery = {
    get matches() {
      return isDark;
    },
    media: "(prefers-color-scheme: dark)",
    addEventListener: (_type: string, listener: (event: MediaQueryListEvent) => void) => listeners.add(listener),
    removeEventListener: (_type: string, listener: (event: MediaQueryListEvent) => void) => listeners.delete(listener),
  } as unknown as MediaQueryList;

  Object.defineProperty(window, "matchMedia", {
    configurable: true,
    value: () => mediaQuery,
  });

  return {
    setDark(nextDark: boolean) {
      isDark = nextDark;
      listeners.forEach((listener) => listener({ matches: nextDark } as MediaQueryListEvent));
    },
  };
}

beforeEach(() => {
  window.localStorage.clear();
  mockSystemTheme(false);
  fetchMock = vi.fn(async (input: RequestInfo | URL) => {
    if (String(input).includes("/api/v1/auth/me")) {
      return new Response(JSON.stringify(sessionUser), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    }
    if (String(input).includes("/api/v1/accounts")) {
      return new Response("[]", {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    }
    if (String(input).includes("/api/v1/dashboard")) {
      return new Response(JSON.stringify({
        from: "2026-01-01", to: null, totalAccounts: 0, activeAccounts: 0, excludedAccounts: 0, activeGoals: 0,
        currencies: [], goals: [],
      }), { status: 200 });
    }
    if (String(input).includes("/api/v1/transactions")) {
      return new Response(JSON.stringify({ items: [], page: 0, size: 6, totalItems: 0 }), { status: 200 });
    }
    return new Response(null, { status: 404 });
  });
  vi.stubGlobal("fetch", fetchMock);
});

afterEach(() => {
  cleanup();
  window.localStorage.clear();
  window.history.replaceState(null, "", "/");
  vi.unstubAllGlobals();
  delete document.documentElement.dataset.theme;
});

describe("FINWATCH application shell", () => {
  it("shows a real public landing page and routes its primary call to registration", async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      if (String(input).includes("/api/v1/auth/me")) {
        return new Response('{"detail":"An authenticated user is required"}', { status: 401 });
      }
      return new Response(null, { status: 404 });
    });
    render(<App />);

    expect(await screen.findByRole("heading", { name: /Know where you stand/ })).toBeTruthy();
    expect(screen.queryByText(/GH₵\s?24,680\.50/)).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Create your account" }));

    expect(await screen.findByRole("heading", { name: "Create your account", level: 2 })).toBeTruthy();
    expect(window.location.pathname).toBe("/register");
  });

  it.each([
    ["/terms", "Terms of Service"],
    ["/privacy", "Privacy Policy"],
  ])("keeps signed-out visitors on %s instead of redirecting to sign in", async (policyPath, heading) => {
    fetchMock.mockImplementation(async () =>
      new Response('{"detail":"An authenticated user is required"}', { status: 401 }));
    window.history.replaceState(null, "", policyPath);
    render(<App />);
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 0));
    });

    expect(screen.getByRole("heading", { name: heading, level: 1 })).toBeTruthy();
    expect(window.location.pathname).toBe(policyPath);
  });

  it("keeps Light, Dark and System theme switching available on public landing and auth pages", async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      if (String(input).includes("/api/v1/auth/me")) {
        return new Response('{"detail":"An authenticated user is required"}', { status: 401 });
      }
      return new Response(null, { status: 404 });
    });
    render(<App />);

    await screen.findByRole("heading", { name: /Know where you stand/ });
    fireEvent.click(screen.getByLabelText("Appearance options"));
    const themeMenu = screen.getByRole("group", { name: "Appearance theme" });
    fireEvent.click(within(themeMenu).getByRole("button", { name: "Light" }));
    expect(document.documentElement.dataset.theme).toBe("light");

    const headerActions = document.querySelector<HTMLElement>(".landing-header-actions");
    if (!headerActions) throw new Error("Landing header actions should be visible.");
    fireEvent.click(within(headerActions).getByRole("button", { name: "Sign in" }));
    expect(await screen.findByRole("heading", { name: "Welcome back" })).toBeTruthy();
    expect(screen.getByLabelText("Appearance options")).toBeTruthy();
  });

  it("shows a truthful overview without demo identity, balances, or transactions", async () => {
    await renderApp();

    expect(screen.getByRole("heading", { name: "Overview", level: 1 })).toBeTruthy();
    expect(await screen.findByRole("heading", { name: "Start with your first account" })).toBeTruthy();
    expect(screen.queryByText("Akosua Mensah")).toBeNull();
    expect(screen.queryByText(/GH₵\s?24,680\.50/)).toBeNull();
    expect(screen.queryByText("Shoprite Accra Mall")).toBeNull();
    expect(screen.queryByText("Monthly salary")).toBeNull();
  });

  it.each([
    ["GH", "/", "Overview"],
    [null, "/onboarding", "Set up your account"],
  ])("opens the right page after signing in when the country is %s", async (countryCode, path, heading) => {
    const usual = fetchMock.getMockImplementation() as typeof fetch;
    let signedIn = false;
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/api/v1/auth/csrf")) return new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}');
      if (url.includes("/api/v1/auth/login") || (signedIn && url.includes("/api/v1/auth/me"))) {
        signedIn = true;
        return new Response(JSON.stringify({ ...sessionUser, countryCode }));
      }
      if (url.includes("/api/v1/auth/me")) return new Response("", { status: 401 });
      if (url.includes("/api/v1/countries")) return new Response("[]");
      if (url.includes("/api/v1/onboarding")) return new Response('{"securityQuestionConfigured":false}');
      return usual(input);
    });
    window.history.replaceState(null, "", "/login");
    render(<App />);
    fireEvent.change(await screen.findByLabelText("Email address"), { target: { value: "person@example.test" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "correct-horse" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));

    expect(await screen.findByRole("heading", { name: heading, level: 1 })).toBeTruthy();
    expect(window.location.pathname).toBe(path);
  });

  it("shows the loader exactly until the page's data arrives, however long that takes", async () => {
    const usual = fetchMock.getMockImplementation() as typeof fetch;
    const waiting: Record<string, () => void> = {};
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const path = new URL(String(input), "http://localhost").pathname;
      await new Promise<void>((resolve) => { waiting[path] = resolve; });
      return usual(input);
    });
    const loader = () => document.querySelector(".matrix-loader");
    const arrive = (path: string) => act(async () => waiting[path]());
    render(<App />);

    expect(screen.getByText("Opening…")).toBeTruthy();
    expect(screen.queryByRole("heading", { name: /Know where you stand/ })).toBeNull();
    await arrive("/api/v1/auth/me");
    expect(screen.getByText("Loading your overview…")).toBeTruthy();
    await arrive("/api/v1/dashboard");
    await arrive("/api/v1/transactions");
    expect(loader()).toBeTruthy();
    await arrive("/api/v1/accounts");
    expect(await screen.findByRole("heading", { name: "Start with your first account" })).toBeTruthy();
    expect(loader()).toBeNull();

    // A page that needs no data opens at once.
    fireEvent.click(within(screen.getByLabelText("Main navigation")).getByRole("button", { name: "Investments" }));
    expect(loader()).toBeNull();
  });

  it("navigates to sections and marks the active destination", async () => {
    await renderApp();
    const sidebar = screen.getByLabelText("Main navigation");

    fireEvent.click(within(sidebar).getByRole("button", { name: "Accounts" }));

    expect(screen.getByRole("heading", { name: "Accounts", level: 1 })).toBeTruthy();
    expect(within(sidebar).getByRole("button", { name: "Accounts" }).getAttribute("aria-current")).toBe("page");
    expect(await screen.findByRole("heading", { name: "No accounts yet" })).toBeTruthy();
  });

  it("navigates with the mobile primary navigation", async () => {
    await renderApp();
    const mobileNavigation = screen.getByRole("navigation", { name: "Primary navigation" });

    fireEvent.click(within(mobileNavigation).getByRole("button", { name: "Accounts" }));

    expect(screen.getByRole("heading", { name: "Accounts", level: 1 })).toBeTruthy();
    expect(within(mobileNavigation).getByRole("button", { name: "Accounts" }).getAttribute("aria-current")).toBe("page");
  });

  it("opens More navigation and routes to its selected section", async () => {
    await renderApp();

    fireEvent.click(screen.getByRole("button", { name: "More" }));
    const moreNavigation = screen.getByRole("navigation", { name: "More navigation" });
    fireEvent.click(within(moreNavigation).getByRole("button", { name: "Reports" }));

    expect(screen.getByRole("heading", { name: "Reports", level: 1 })).toBeTruthy();
    expect(screen.queryByRole("navigation", { name: "More navigation" })).toBeNull();
  });

  it("closes More navigation when tapping elsewhere", async () => {
    await renderApp();
    fireEvent.click(screen.getByRole("button", { name: "More" }));
    fireEvent.pointerDown(screen.getByRole("navigation", { name: "More navigation" }));
    expect(screen.getByRole("navigation", { name: "More navigation" })).toBeTruthy();

    fireEvent.pointerDown(screen.getByRole("main"));
    expect(screen.queryByRole("navigation", { name: "More navigation" })).toBeNull();
  });

  it("closes More navigation with Escape", async () => {
    await renderApp();

    fireEvent.click(screen.getByRole("button", { name: "More" }));
    expect(screen.getByRole("navigation", { name: "More navigation" })).toBeTruthy();

    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.queryByRole("navigation", { name: "More navigation" })).toBeNull();
  });

  it("shows the name once, with the logo, and has one phone menu that reaches every page", async () => {
    await renderApp();
    expect(document.body.textContent?.match(/FINWATCH/g)).toHaveLength(1);
    expect(screen.queryByRole("button", { name: "Open navigation" })).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "More" }));
    const reachable = [
      ...within(screen.getByRole("navigation", { name: "Primary navigation" })).getAllByRole("button"),
      ...within(screen.getByRole("navigation", { name: "More navigation" })).getAllByRole("button"),
    ].map((button) => button.textContent);
    for (const link of document.querySelectorAll(".nav-item")) expect(reachable).toContain(link.getAttribute("aria-label"));
  });

  it("collapses and expands the desktop sidebar", async () => {
    await renderApp();

    fireEvent.click(screen.getByRole("button", { name: "Collapse sidebar" }));
    expect(document.querySelector(".app-shell")?.classList.contains("shell-collapsed")).toBe(true);

    fireEvent.click(screen.getByRole("button", { name: "Expand sidebar" }));
    expect(document.querySelector(".app-shell")?.classList.contains("shell-collapsed")).toBe(false);
  });

  it("persists light and dark appearance selections", async () => {
    await renderApp();

    fireEvent.click(screen.getByRole("button", { name: "Settings" }));
    const appearancePanel = screen.getByRole("region", { name: "Appearance" });
    const themeOptions = within(appearancePanel).getByRole("group", { name: "Appearance theme" });
    fireEvent.click(within(themeOptions).getByRole("button", { name: "Dark" }));

    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(window.localStorage.getItem("finwatch.theme")).toBe("dark");

    fireEvent.click(within(themeOptions).getByRole("button", { name: "Light" }));
    expect(document.documentElement.dataset.theme).toBe("light");
    expect(window.localStorage.getItem("finwatch.theme")).toBe("light");

    fireEvent.click(within(themeOptions).getByRole("button", { name: "System" }));
    expect(document.documentElement.dataset.theme).toBe("light");
    expect(window.localStorage.getItem("finwatch.theme")).toBe("system");
  });

  it("opens the appearance menu and applies a selected theme", async () => {
    await renderApp();

    fireEvent.click(screen.getByLabelText("Appearance options"));
    const themeControl = screen.getByLabelText("Appearance options").closest("details");
    if (!themeControl) throw new Error("Appearance control should be inside a details menu.");

    fireEvent.click(within(themeControl).getByRole("button", { name: "Dark" }));
    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(window.localStorage.getItem("finwatch.theme")).toBe("dark");
  });

  it("follows system theme changes until a fixed theme is selected", async () => {
    const systemTheme = mockSystemTheme(true);
    await renderApp();

    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(window.localStorage.getItem("finwatch.theme")).toBe("system");

    systemTheme.setDark(false);
    expect(document.documentElement.dataset.theme).toBe("light");

    fireEvent.click(screen.getByRole("button", { name: "Settings" }));
    const appearancePanel = screen.getByRole("region", { name: "Appearance" });
    const themeOptions = within(appearancePanel).getByRole("group", { name: "Appearance theme" });
    fireEvent.click(within(themeOptions).getByRole("button", { name: "Dark" }));

    systemTheme.setDark(false);
    expect(document.documentElement.dataset.theme).toBe("dark");
  });

  it("opens settings from the authenticated profile menu", async () => {
    await renderApp();

    fireEvent.click(screen.getByRole("button", { name: "Open profile menu" }));
    fireEvent.click(within(screen.getByRole("group", { name: "Profile options" }))
      .getByRole("button", { name: "Settings" }));

    expect(screen.getByRole("heading", { name: "Settings", level: 1 })).toBeTruthy();
  });

  it("clears the authenticated session after the server confirms sign-out", async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      if (String(input).includes("/api/v1/auth/me")) {
        return new Response(JSON.stringify(sessionUser), { status: 200 });
      }
      if (String(input).includes("/api/v1/auth/csrf")) {
        return new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 });
      }
      if (String(input).includes("/api/v1/auth/logout")) {
        return new Response(null, { status: 204 });
      }
      return new Response(null, { status: 404 });
    });
    await renderApp();

    fireEvent.click(screen.getByRole("button", { name: "Open profile menu" }));
    fireEvent.click(within(screen.getByRole("group", { name: "Profile options" }))
      .getByRole("button", { name: "Sign out" }));

    expect(await screen.findByRole("heading", { name: "Welcome back" })).toBeTruthy();
    expect(fetchMock.mock.calls.some(([url]) => String(url).includes("/api/v1/auth/logout"))).toBe(true);
  });
});
