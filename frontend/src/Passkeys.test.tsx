import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AuthPage } from "./components/AuthPage";
import { PasskeySettings } from "./components/PasskeySettings";

const user = {
  id: "user-1", tenantId: "tenant-1", email: "person@example.test", displayName: "Test User", role: "OWNER",
  countryCode: "GH", defaultCurrency: "GHS",
};
const phone = { id: "p1", name: "My iPhone", synced: true, createdAt: "2026-12-01T10:00:00Z", lastUsedAt: null };

let passkeys: unknown[];
let sent: { method: string; path: string; body: unknown }[];
let answers: Record<string, () => Response>;
const create = vi.fn();
const get = vi.fn();

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });
const buffer = (...bytes: number[]) => new Uint8Array(bytes).buffer;

beforeEach(() => {
  passkeys = [phone];
  sent = [];
  answers = {
    "POST /api/v1/auth/passkeys/sign-in/options": () => json({ challenge: "-_8B", rpId: "localhost", timeout: 300000 }),
    "POST /api/v1/auth/passkeys/sign-in": () => json(user),
    "POST /api/v1/auth/passkeys/options": () => json({
      challenge: "AQID", rp: { id: "localhost", name: "FINWATCH" },
      user: { id: "BAUG", name: user.email, displayName: user.displayName },
      pubKeyCredParams: [{ type: "public-key", alg: -7 }], excludeCredentials: [{ id: "BwgJ", transports: [] }],
    }),
    "POST /api/v1/auth/passkeys": () => new Response(null, { status: 204 }),
    "DELETE /api/v1/auth/passkeys/p1": () => new Response(null, { status: 204 }),
  };
  vi.stubGlobal("fetch", vi.fn(async (input: string, init?: RequestInit) => {
    const path = new URL(input, "http://localhost").pathname;
    const method = init?.method ?? "GET";
    if (path === "/api/v1/auth/csrf") return json({ headerName: "X-XSRF-TOKEN", token: "csrf" });
    if (method === "GET") return json(passkeys);
    sent.push({ method, path, body: init?.body ? JSON.parse(String(init.body)) : null });
    return answers[`${method} ${path}`]();
  }));
  vi.stubGlobal("PublicKeyCredential", class {});
  Object.defineProperty(navigator, "credentials", { configurable: true, value: { create, get } });
  create.mockReset().mockResolvedValue({
    id: "Cg", rawId: buffer(10), type: "public-key",
    response: { clientDataJSON: buffer(1), attestationObject: buffer(2), getTransports: () => ["internal"] },
  });
  get.mockReset().mockResolvedValue({
    id: "Cg", rawId: buffer(10), type: "public-key",
    response: {
      clientDataJSON: buffer(1), authenticatorData: buffer(2), signature: buffer(251, 255), userHandle: buffer(4, 5, 6),
    },
  });
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  Reflect.deleteProperty(navigator, "credentials");
});

function signInPage() {
  const onSignedIn = vi.fn();
  render(
    <AuthPage
      view="login" token="" email="" theme="system" sessionNotice=""
      onNavigate={vi.fn()} onThemeChange={vi.fn()} onSignedIn={onSignedIn}
    />,
  );
  return onSignedIn;
}

describe("passkeys", () => {
  it("signs in without an email or password", async () => {
    const onSignedIn = signInPage();
    fireEvent.click(screen.getByRole("button", { name: "Sign in with a passkey" }));
    await waitFor(() => expect(onSignedIn).toHaveBeenCalledWith(user));
    const asked = get.mock.calls[0][0].publicKey;
    expect([...asked.challenge]).toEqual([251, 255, 1]);
    expect(asked.userVerification).toBe("required");
    expect(asked.allowCredentials).toBeUndefined();
    expect(sent[1].body).toEqual({
      credential: {
        id: "Cg", rawId: "Cg", type: "public-key", clientExtensionResults: {},
        response: { clientDataJSON: "AQ", authenticatorData: "Ag", signature: "-_8", userHandle: "BAUG" },
      },
    });
  });

  it("leaves the password form ready when the prompt is cancelled or the passkey is refused", async () => {
    const onSignedIn = signInPage();
    get.mockRejectedValueOnce(new DOMException("private detail", "NotAllowedError"));
    fireEvent.click(screen.getByRole("button", { name: "Sign in with a passkey" }));
    expect((await screen.findByRole("alert")).textContent).toBe("No passkey was used. Try again when you are ready.");
    answers["POST /api/v1/auth/passkeys/sign-in"] = () => json({ detail: "That passkey did not work." }, 401);
    fireEvent.click(screen.getByRole("button", { name: "Sign in with a passkey" }));
    expect(await screen.findByText("That passkey did not work.")).toBeTruthy();
    expect(onSignedIn).not.toHaveBeenCalled();
    expect((screen.getByRole("button", { name: "Sign in" }) as HTMLButtonElement).disabled).toBe(false);
  });

  it("explains when the address is not the one passkeys belong to", async () => {
    answers["POST /api/v1/auth/passkeys/sign-in/options"] = () => json({ challenge: "AQ", rpId: "finwatch.test" });
    signInPage();
    fireEvent.click(screen.getByRole("button", { name: "Sign in with a passkey" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Passkeys work only at finwatch.test");
    expect(get).not.toHaveBeenCalled();
  });

  it("keeps only the password where the browser has no passkeys", async () => {
    vi.stubGlobal("PublicKeyCredential", undefined);
    signInPage();
    expect(screen.queryByRole("button", { name: "Sign in with a passkey" })).toBeNull();
    expect(screen.getByLabelText("Password")).toBeTruthy();
    cleanup();
    render(<PasskeySettings onChanged={() => undefined} />);
    expect(await screen.findByText("My iPhone")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Add a passkey" })).toBeNull();
    expect(screen.getByText(/need a secure/)).toBeTruthy();
  });

  it("adds a passkey after the password, and lets the person try again", async () => {
    passkeys = [];
    render(<PasskeySettings onChanged={() => undefined} />);
    const add = await screen.findByRole("button", { name: "Add a passkey" });
    await waitFor(() => expect((add as HTMLButtonElement).disabled).toBe(false));
    fireEvent.click(add);
    const dialog = within(screen.getByRole("dialog"));
    const go = () => fireEvent.click(dialog.getByRole("button", { name: "Continue" }));
    go();
    expect(dialog.getByRole("alert").textContent).toBe("Enter your current password.");
    expect(sent).toEqual([]);
    fireEvent.change(dialog.getByLabelText("Name"), { target: { value: " My phone " } });
    fireEvent.change(dialog.getByLabelText("Current password"), { target: { value: "correct-horse-battery" } });
    create.mockRejectedValueOnce(new DOMException("", "InvalidStateError"));
    go();
    expect(await dialog.findByText("This device already has a passkey for your account.")).toBeTruthy();
    passkeys = [phone];
    go();
    expect(await screen.findByText("My phone can now sign you in.")).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(await screen.findByText("My iPhone")).toBeTruthy();

    const asked = create.mock.calls[1][0].publicKey;
    expect(asked.authenticatorSelection.userVerification).toBe("required");
    expect(asked.authenticatorSelection.authenticatorAttachment).toBeUndefined();
    expect([...asked.excludeCredentials[0].id]).toEqual([7, 8, 9]);
    expect(sent[0].body).toEqual({ password: "correct-horse-battery" });
    expect(sent.at(-1)?.body).toEqual({
      name: "My phone",
      credential: {
        id: "Cg", rawId: "Cg", type: "public-key", clientExtensionResults: {},
        response: { clientDataJSON: "AQ", attestationObject: "Ag", transports: ["internal"] },
      },
    });
  });

  it("removes a passkey only after a confirmation", async () => {
    const confirm = vi.fn().mockReturnValueOnce(false).mockReturnValue(true);
    vi.stubGlobal("confirm", confirm);
    render(<PasskeySettings onChanged={() => undefined} />);
    const remove = await screen.findByRole("button", { name: "Remove My iPhone" });
    expect(screen.getByText(/not used yet/)).toBeTruthy();
    fireEvent.click(remove);
    expect(sent).toEqual([]);
    passkeys = [];
    fireEvent.click(remove);
    expect(await screen.findByText(/My iPhone removed/)).toBeTruthy();
    expect(sent[0]).toEqual({ method: "DELETE", path: "/api/v1/auth/passkeys/p1", body: null });
    expect(screen.queryByRole("list", { name: "Your passkeys" })).toBeNull();
  });
});
