import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { App } from "./App";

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
});

afterEach(() => {
  cleanup();
  window.localStorage.clear();
  delete document.documentElement.dataset.theme;
});

describe("FINWATCH dashboard", () => {
  it("renders clearly labeled sample financial figures", () => {
    render(<App />);

    expect(screen.getByRole("heading", { name: "Good afternoon, Akosua" })).toBeTruthy();
    expect(screen.getByText(/illustrative sample figures, not your actual finances/i)).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Income vs. expenses" })).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Activity overview" })).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Recent transactions" })).toBeTruthy();
  });

  it("filters sample transactions by type and search", () => {
    render(<App />);

    fireEvent.click(screen.getByRole("button", { name: "Expenses" }));
    expect(screen.getByText("Shoprite Accra Mall")).toBeTruthy();
    expect(screen.queryByText("Kofi Mensah")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Income" }));
    expect(screen.getByText("Kofi Mensah")).toBeTruthy();
    expect(screen.queryByText("Shoprite Accra Mall")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Search transactions" }));
    fireEvent.change(screen.getByRole("textbox", { name: "Search transactions" }), {
      target: { value: "salary" },
    });
    expect(screen.getByText("Monthly salary")).toBeTruthy();
    expect(screen.queryByText("Kofi Mensah")).toBeNull();
  });

  it("adds a transaction to local sample data only", () => {
    render(<App />);

    fireEvent.click(screen.getByRole("button", { name: "Record transaction" }));
    const dialog = screen.getByRole("dialog", { name: "Record a transaction" });
    fireEvent.change(within(dialog).getByLabelText("Description"), {
      target: { value: "Weekend market" },
    });
    fireEvent.change(within(dialog).getByLabelText("Amount (GH₵)"), {
      target: { value: "125.50" },
    });
    fireEvent.click(within(dialog).getByRole("button", { name: "Add to sample" }));

    expect(screen.getByText("Weekend market")).toBeTruthy();
    expect(screen.getByRole("status").textContent).toContain("sample activity only");
  });

  it("validates a sample transaction amount before adding", () => {
    render(<App />);

    fireEvent.click(screen.getByRole("button", { name: "Record transaction" }));
    const dialog = screen.getByRole("dialog", { name: "Record a transaction" });
    fireEvent.change(within(dialog).getByLabelText("Description"), {
      target: { value: "Weekend market" },
    });
    fireEvent.change(within(dialog).getByLabelText("Amount (GH₵)"), {
      target: { value: "0" },
    });
    fireEvent.click(within(dialog).getByRole("button", { name: "Add to sample" }));

    expect(within(dialog).getByRole("alert").textContent).toBe("Enter an amount greater than zero.");
    expect(screen.queryByText("Weekend market")).toBeNull();
  });

  it("supports dark, light, and system themes with persistence and live system updates", () => {
    const systemTheme = mockSystemTheme(true);
    const { unmount } = render(<App />);

    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(window.localStorage.getItem("finwatch.theme")).toBe("system");

    fireEvent.click(screen.getByRole("button", { name: "Open profile menu" }));
    expect(screen.getByRole("button", { name: "System Default" }).getAttribute("aria-pressed")).toBe("true");

    fireEvent.click(screen.getByRole("button", { name: "Light Mode" }));
    expect(document.documentElement.dataset.theme).toBe("light");
    expect(window.localStorage.getItem("finwatch.theme")).toBe("light");

    unmount();
    render(<App />);
    expect(document.documentElement.dataset.theme).toBe("light");
    fireEvent.click(screen.getByRole("button", { name: "Open profile menu" }));

    fireEvent.click(screen.getByRole("button", { name: "Dark Mode" }));
    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(window.localStorage.getItem("finwatch.theme")).toBe("dark");

    fireEvent.click(screen.getByRole("button", { name: "System Default" }));
    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(window.localStorage.getItem("finwatch.theme")).toBe("system");
    systemTheme.setDark(false);
    expect(document.documentElement.dataset.theme).toBe("light");

    cleanup();
    render(<App />);
    expect(document.documentElement.dataset.theme).toBe("light");
    expect(screen.getByRole("button", { name: "Open profile menu" }).getAttribute("aria-expanded")).toBe("false");
  });
});
