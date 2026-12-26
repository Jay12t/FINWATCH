import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "./App";

let deletions: unknown[];
let refuseDeletion: boolean;
let passwordChanges: unknown[];
let signIns: unknown[] | null;

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status });
}

beforeEach(() => {
  deletions = [];
  refuseDeletion = false;
  passwordChanges = [];
  signIns = [];
  window.localStorage.clear();
  window.history.replaceState(null, "", "/settings");
  Object.defineProperty(window, "matchMedia", {
    configurable: true,
    value: () => ({ matches: false, addEventListener: vi.fn(), removeEventListener: vi.fn() }),
  });
  vi.stubGlobal("fetch", vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const path = new URL(String(input), "http://localhost").pathname;
    if (path === "/api/v1/auth/me") {
      return json({
        id: "user-1", tenantId: "tenant-1", email: "person@example.test", displayName: "Test User", role: "OWNER",
        countryCode: "GH", defaultCurrency: "GHS",
      });
    }
    if (path === "/api/v1/auth/csrf") return json({ headerName: "X-XSRF-TOKEN", token: "csrf" });
    if (path === "/api/v1/countries" || path === "/api/v1/auth/passkeys") return json([]);
    if (path === "/api/v1/auth/sign-ins") return signIns ? json(signIns) : json({}, 500);
    if (path === "/api/v1/auth/password-change") {
      const change = JSON.parse(String(init?.body));
      passwordChanges.push(change);
      return change.currentPassword === "wrong"
        ? json({ detail: "Your current password is not correct." }, 400)
        : new Response(null, { status: 204 });
    }
    if (path === "/api/v1/auth/account-deletion") {
      deletions.push(JSON.parse(String(init?.body)));
      return refuseDeletion ? json({ detail: "That password is not correct." }, 400) : new Response(null, { status: 204 });
    }
    return new Response(null, { status: 404 });
  }));
});

afterEach(() => {
  cleanup();
  window.localStorage.clear();
  window.history.replaceState(null, "", "/");
  vi.unstubAllGlobals();
});

async function openDeletion() {
  render(<App />);
  fireEvent.click(await screen.findByRole("button", { name: "Delete account" }));
}

function confirmDeletion(password: string, word: string) {
  fireEvent.change(screen.getByLabelText("Your password"), { target: { value: password } });
  fireEvent.change(screen.getByLabelText("Type DELETE to confirm"), { target: { value: word } });
  fireEvent.click(screen.getByRole("button", { name: "Delete forever" }));
}

describe("settings", () => {
  it("shows the signed-in person's own profile", async () => {
    render(<App />);
    const profile = within(await screen.findByRole("region", { name: "Profile" }));

    expect(profile.getByText("Test User")).toBeTruthy();
    expect(profile.getByText("person@example.test")).toBeTruthy();
    expect(screen.queryByText(/later stage/)).toBeNull();
  });

  it("changes the password only when the entries are valid", async () => {
    render(<App />);
    fireEvent.click(await screen.findByRole("button", { name: "Change password" }));
    const dialog = within(screen.getByRole("dialog", { name: "Change your password" }));
    const submit = (current: string, next: string, repeated: string) => {
      fireEvent.change(dialog.getByLabelText("Current password"), { target: { value: current } });
      fireEvent.change(dialog.getByLabelText("New password"), { target: { value: next } });
      fireEvent.change(dialog.getByLabelText("Repeat the new password"), { target: { value: repeated } });
      fireEvent.click(dialog.getByRole("button", { name: "Change password" }));
    };

    submit("old-long-password", "short", "short");
    expect(dialog.getByRole("alert").textContent).toContain("at least 12");
    submit("old-long-password", "old-long-password", "old-long-password");
    expect(dialog.getByRole("alert").textContent).toContain("different");
    submit("old-long-password", "new-long-password", "new-long-passwort");
    expect(dialog.getByRole("alert").textContent).toContain("do not match");
    expect(passwordChanges).toEqual([]);

    submit("wrong", "new-long-password", "new-long-password");
    expect(await dialog.findByText("Your current password is not correct.")).toBeTruthy();

    submit("old-long-password", "new-long-password", "new-long-password");
    expect(await screen.findByText(/Password changed/)).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(passwordChanges.at(-1)).toEqual({
      currentPassword: "old-long-password", newPassword: "new-long-password",
    });
  });

  it("shows who opened the account, with wrong passwords standing out", async () => {
    const entry = (action: string, at: string, more = {}) =>
      ({ action, at, device: "Chrome on Windows", count: 1, current: false, ...more });
    signIns = [
      entry("SIGNED_IN", "2026-12-26T14:43:00Z", { current: true }),
      entry("SIGN_IN_FAILED", "2026-12-25T09:00:00Z", { device: "Firefox on Linux", count: 7 }),
      entry("SIGNED_IN_WITH_PASSKEY", "2026-12-24T09:00:00Z", { device: "Safari on iPhone" }),
      entry("PASSKEY_ADDED", "2026-12-23T09:00:00Z", { device: null }),
      entry("PASSWORD_CHANGED", "2026-12-22T09:00:00Z"),
      entry("PASSWORD_RESET", "2026-12-21T09:00:00Z"),
    ];
    render(<App />);
    const history = within(await screen.findByRole("region", { name: "Sign-in history" }));
    const list = await history.findByRole("list", { name: "Your sign-ins" });
    let rows = within(list).getAllByRole("listitem");

    expect(rows).toHaveLength(5);
    expect(rows[0].textContent).toContain("Chrome on Windows · 26 Dec 2026");
    expect(rows[0].textContent).toContain("This device");
    expect(rows[1].textContent).toContain("Wrong password, 7 times");
    expect(rows[1].textContent).not.toContain("This device");
    expect(rows[2].textContent).toContain("Signed in with a passkey");
    expect(rows[3].textContent).not.toContain("null");

    fireEvent.click(history.getByRole("button", { name: "Show all 6" }));
    rows = within(list).getAllByRole("listitem");
    expect(rows).toHaveLength(6);
    expect(rows[5].textContent).toContain("Password reset by email");
    expect(history.queryByRole("button")).toBeNull();
  });

  it("adds the change to the history after a new password", async () => {
    render(<App />);
    const history = within(await screen.findByRole("region", { name: "Sign-in history" }));
    expect(await history.findByText(/Nothing yet/)).toBeTruthy();
    signIns = [{
      action: "PASSWORD_CHANGED", at: "2026-12-26T14:43:00Z", device: "Safari on Mac", count: 1, current: false,
    }];
    fireEvent.click(screen.getByRole("button", { name: "Change password" }));
    const dialog = within(screen.getByRole("dialog"));
    fireEvent.change(dialog.getByLabelText("Current password"), { target: { value: "old-long-password" } });
    fireEvent.change(dialog.getByLabelText("New password"), { target: { value: "new-long-password" } });
    fireEvent.change(dialog.getByLabelText("Repeat the new password"), { target: { value: "new-long-password" } });
    fireEvent.click(dialog.getByRole("button", { name: "Change password" }));

    expect(await history.findByText("Password changed")).toBeTruthy();
  });

  it("says so when the history cannot be loaded, and keeps the other settings", async () => {
    signIns = null;
    render(<App />);
    const history = within(await screen.findByRole("region", { name: "Sign-in history" }));

    expect((await history.findByRole("alert")).textContent).toContain("could not be loaded");
    expect(screen.getByRole("button", { name: "Change password" })).toBeTruthy();
  });

  it("asks why, confirms, deletes and returns to sign in", async () => {
    await openDeletion();
    fireEvent.click(screen.getByLabelText("It’s hard to use"));
    fireEvent.change(screen.getByLabelText("Anything else? (optional)"), { target: { value: " Too many steps " } });
    fireEvent.click(screen.getByRole("button", { name: "Continue" }));
    await screen.findByRole("dialog", { name: "Delete your account?" });
    expect(deletions).toEqual([]);

    confirmDeletion("my-long-password", "delete");

    expect(await screen.findByText("Your account and all its data have been deleted.")).toBeTruthy();
    expect(window.location.pathname).toBe("/login");
    expect(deletions).toEqual([{ password: "my-long-password", reason: "HARD_TO_USE", comment: "Too many steps" }]);
  });

  it("lets the person skip the survey but never the confirmation", async () => {
    await openDeletion();
    fireEvent.click(screen.getByRole("button", { name: "Skip and continue" }));
    await screen.findByRole("dialog", { name: "Delete your account?" });

    confirmDeletion("", "DELETE");
    expect(screen.getByRole("alert").textContent).toContain("Enter your password");
    confirmDeletion("my-long-password", "yes");
    expect(screen.getByRole("alert").textContent).toContain("Type DELETE");
    expect(deletions).toEqual([]);

    confirmDeletion("my-long-password", "DELETE");
    await screen.findByText(/have been deleted/);
    expect(deletions).toEqual([{ password: "my-long-password", reason: null, comment: null }]);
  });

  it("keeps the person signed in when the password is wrong or they cancel", async () => {
    refuseDeletion = true;
    await openDeletion();
    fireEvent.click(screen.getByRole("button", { name: "Skip and continue" }));
    await screen.findByRole("dialog", { name: "Delete your account?" });
    confirmDeletion("wrong-password", "DELETE");

    expect((await screen.findByRole("alert")).textContent).toContain("That password is not correct.");
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(screen.getByRole("heading", { name: "Settings", level: 1 })).toBeTruthy();
  });
});
