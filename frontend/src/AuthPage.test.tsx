import { afterEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { AuthPage } from "./components/AuthPage";
import type { AuthView } from "./components/AuthPage";

function renderAuth(view: AuthView, token = "", email = "") {
  render(
    <AuthPage
      view={view}
      token={token}
      email={email}
      theme="system"
      sessionNotice=""
      onNavigate={vi.fn()}
      onThemeChange={vi.fn()}
      onSignedIn={vi.fn()}
    />,
  );
}

/** Answers the country list itself, so each test's mock only sees the requests it is about. */
function stubRegistrationFetch(fetchMock: ReturnType<typeof vi.fn>, invitationRequired: boolean | null = false) {
  vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) =>
    String(input).endsWith("/api/v1/auth/registration")
      ? Promise.resolve(new Response(JSON.stringify({ invitationRequired }), { status: invitationRequired === null ? 500 : 200 }))
      : String(input).endsWith("/api/v1/countries")
      ? Promise.resolve(new Response(JSON.stringify([
        { code: "GH", alpha3Code: "GHA", name: "Ghana", diallingCode: "+233", currencyCode: "GHS" },
      ])))
      : (fetchMock as unknown as typeof fetch)(input, init));
}

async function completeRegistrationForm() {
  await screen.findByRole("option", { name: "Ghana" });
  fireEvent.change(screen.getByLabelText("Country of residence"), { target: { value: "GH" } });
  fireEvent.change(screen.getByLabelText("First name"), { target: { value: " Taylor " } });
  fireEvent.change(screen.getByLabelText("Surname"), { target: { value: "Example" } });
  fireEvent.change(screen.getByLabelText("Email address"), { target: { value: "taylor@example.test" } });
  fireEvent.change(screen.getByLabelText("Date of birth"), { target: { value: "1990-01-01" } });
  fireEvent.change(screen.getByLabelText("Password"), { target: { value: "a-secure-passphrase-9" } });
  fireEvent.change(screen.getByLabelText("Confirm password"), { target: { value: "a-secure-passphrase-9" } });
  agreeToPolicies();
}

function agreeToPolicies() {
  fireEvent.click(screen.getByRole("checkbox"));
  fireEvent.click(screen.getByRole("button", { name: "I agree" }));
}

/** The test browser has no layout, so the length of the text is set by hand. */
function setTextLength(scrollHeight: number, clientHeight: number) {
  vi.spyOn(HTMLElement.prototype, "scrollHeight", "get").mockReturnValue(scrollHeight);
  vi.spyOn(HTMLElement.prototype, "clientHeight", "get").mockReturnValue(clientHeight);
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe("authentication forms", () => {
  it("submits a login using the CSRF token and passes the authenticated user to the app", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response(
        '{"id":"user-1","tenantId":"tenant-1","email":"person@example.test","displayName":"Test User","role":"USER","countryCode":"GH"}',
        { status: 200, headers: { "Content-Type": "application/json" } },
      ));
    vi.stubGlobal("fetch", fetchMock);
    const onSignedIn = vi.fn();
    render(
      <AuthPage
        view="login"
        token=""
        email=""
        theme="system"
        sessionNotice=""
        onNavigate={vi.fn()}
        onThemeChange={vi.fn()}
        onSignedIn={onSignedIn}
      />,
    );

    fireEvent.change(screen.getByLabelText("Email address"), { target: { value: " person@example.test " } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "correct-horse" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));

    await waitFor(() => {
      expect(onSignedIn).toHaveBeenCalledWith({
        id: "user-1",
        tenantId: "tenant-1",
        email: "person@example.test",
        displayName: "Test User",
        role: "USER",
        countryCode: "GH",
        defaultCurrency: null,
      });
    });
    const requestBody = String(fetchMock.mock.calls[1][1]?.body);
    expect(requestBody).toContain('"email":"person@example.test"');
  });

  it("reports disabled email delivery without pretending registration succeeded", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response('{"detail":"Email delivery is not configured."}', { status: 503 }));
    stubRegistrationFetch(fetchMock);
    renderAuth("register");

    await completeRegistrationForm();
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    expect((await screen.findByRole("alert")).textContent).toContain("Email delivery is not configured.");
    expect(screen.queryByRole("status")).toBeNull();
  });

  it("asks for an invitation code only when one is needed", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response('{"detail":"That invitation code is not right."}', { status: 400 }));
    stubRegistrationFetch(fetchMock, true);
    renderAuth("register");
    const code = await screen.findByLabelText("Invitation code");
    expect(screen.getByText(/small test/)).toBeTruthy();

    await completeRegistrationForm();
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Enter your invitation code.");
    expect(fetchMock).not.toHaveBeenCalled();

    fireEvent.change(code, { target: { value: " wrong-code-1 " } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));
    expect(await screen.findByText("That invitation code is not right.")).toBeTruthy();
    expect(JSON.parse(String(fetchMock.mock.calls[1][1]?.body)).displayName).toBe("Taylor Example");
    expect(JSON.parse(String(fetchMock.mock.calls[1][1]?.body)).inviteCode).toBe("wrong-code-1");
  });

  it("needs both a first name and a surname", async () => {
    const fetchMock = vi.fn();
    stubRegistrationFetch(fetchMock);
    renderAuth("register");
    await completeRegistrationForm();
    fireEvent.change(screen.getByLabelText("Surname"), { target: { value: " " } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Enter your surname.");
    fireEvent.change(screen.getByLabelText("First name"), { target: { value: "" } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Enter your first name.");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("does not mention invitations when anyone may join", async () => {
    stubRegistrationFetch(vi.fn());
    renderAuth("register");
    await completeRegistrationForm();
    expect(screen.queryByLabelText("Invitation code")).toBeNull();
  });

  it("still takes a code when it cannot tell whether one is needed", async () => {
    stubRegistrationFetch(vi.fn(), null);
    renderAuth("register");
    await screen.findByLabelText("Invitation code");
    expect(screen.getByText("Only if you were given one.")).toBeTruthy();
  });

  it("does not describe a rejected anonymous registration as an expired session", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-XSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response(null, { status: 401 }));
    stubRegistrationFetch(fetchMock);
    renderAuth("register");

    await completeRegistrationForm();
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    const error = await screen.findByRole("alert");
    expect(error.textContent).toContain("This authentication request was rejected.");
    expect(error.textContent).not.toContain("Your session has ended.");
  });

  it("continues to code verification after backend accepts registration", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response(
        '{"message":"If the supplied address is eligible, verification instructions will be sent."}',
        { status: 202 },
      ));
    stubRegistrationFetch(fetchMock);
    const onNavigate = vi.fn();
    render(
      <AuthPage
        view="register"
        token=""
        email=""
        theme="system"
        sessionNotice=""
        onNavigate={onNavigate}
        onThemeChange={vi.fn()}
        onSignedIn={vi.fn()}
      />,
    );
    await completeRegistrationForm();
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    await waitFor(() => expect(onNavigate).toHaveBeenCalledWith(
      "/verify-email?email=taylor%40example.test",
    ));
    expect(String(fetchMock.mock.calls[1][1]?.body)).toContain('"dateOfBirth":"1990-01-01"');
    expect(String(fetchMock.mock.calls[1][1]?.body)).toContain('"termsAccepted":true');
    expect(String(fetchMock.mock.calls[1][1]?.body)).toContain('"privacyAccepted":true');
    expect(String(fetchMock.mock.calls[1][1]?.body)).toContain('"countryCode":"GH"');
    expect(String(fetchMock.mock.calls[1][1]?.body)).not.toContain("tenantId");
  });

  it("submits a six-digit verification code using the email query parameter", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal("fetch", fetchMock);
    renderAuth("verify-email", "", "taylor@example.test");

    fireEvent.change(screen.getByLabelText("Six-digit code"), { target: { value: "123456" } });
    fireEvent.click(screen.getByRole("button", { name: "Verify email" }));

    expect((await screen.findByRole("status")).textContent).toContain("Email verified.");
    expect(String(fetchMock.mock.calls[1][0])).toContain("/api/v1/auth/verify-email");
    expect(String(fetchMock.mock.calls[1][1]?.body)).toContain('"email":"taylor@example.test"');
    expect(String(fetchMock.mock.calls[1][1]?.body)).toContain('"code":"123456"');
  });

  it("uses the password-recovery endpoint without revealing whether an email exists", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response(
        '{"message":"If an eligible account exists, password recovery instructions will be sent."}',
        { status: 202 },
      ));
    vi.stubGlobal("fetch", fetchMock);
    renderAuth("recovery");

    fireEvent.change(screen.getByLabelText("Email address"), { target: { value: "person@example.test" } });
    fireEvent.click(screen.getByRole("button", { name: "Send recovery instructions" }));

    expect((await screen.findByRole("status")).textContent).toContain("If an eligible account exists");
    expect(String(fetchMock.mock.calls[1][0])).toContain("/api/v1/auth/password-recovery");
  });

  it("submits verification and password-reset tokens to their implemented endpoints", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response('{"securityQuestion":"What was the name of your first school?"}', { status: 200 }))
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal("fetch", fetchMock);
    const onNavigate = vi.fn();

    render(
      <AuthPage
        view="verify-email"
        token="verification-token"
        email=""
        theme="system"
        sessionNotice=""
        onNavigate={onNavigate}
        onThemeChange={vi.fn()}
        onSignedIn={vi.fn()}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: "Verify email" }));
    expect((await screen.findByRole("status")).textContent).toContain("Email verified.");
    expect(String(fetchMock.mock.calls[1][0])).toContain("/api/v1/auth/verify-email");
    expect(String(fetchMock.mock.calls[1][1]?.body)).toContain('"token":"verification-token"');

    cleanup();
    render(
      <AuthPage
        view="reset-password"
        token="reset-token"
        email=""
        theme="system"
        sessionNotice=""
        onNavigate={onNavigate}
        onThemeChange={vi.fn()}
        onSignedIn={vi.fn()}
      />,
    );
    fireEvent.change(
      await screen.findByLabelText("What was the name of your first school?"),
      { target: { value: "Sample School" } },
    );
    fireEvent.change(screen.getByLabelText("New password"), { target: { value: "another-secure-passphrase-8" } });
    fireEvent.click(screen.getByRole("button", { name: "Update password" }));
    expect((await screen.findByRole("status")).textContent).toContain("Password updated.");
    expect(String(fetchMock.mock.calls[5][0])).toContain("/api/v1/auth/password-reset");
    expect(String(fetchMock.mock.calls[5][1]?.body)).toContain('"newPassword":"another-secure-passphrase-8"');
  });

  it("validates password length and email locally before sending a request", async () => {
    const fetchMock = vi.fn();
    stubRegistrationFetch(fetchMock);
    renderAuth("register");

    fireEvent.change(screen.getByLabelText("First name"), { target: { value: " Taylor " } });
    fireEvent.change(screen.getByLabelText("Surname"), { target: { value: "Example" } });
    fireEvent.change(screen.getByLabelText("Email address"), { target: { value: "not-an-email" } });
    fireEvent.change(screen.getByLabelText("Date of birth"), { target: { value: "1990-01-01" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "short" } });
    agreeToPolicies();
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    expect((await screen.findByRole("alert")).textContent).toContain("Use a password with at least 8 characters.");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("rejects underage registration before making an API request", async () => {
    const fetchMock = vi.fn();
    stubRegistrationFetch(fetchMock);
    renderAuth("register");

    await completeRegistrationForm();
    fireEvent.change(screen.getByLabelText("Date of birth"), { target: { value: "2010-01-01" } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    expect((await screen.findByRole("alert")).textContent).toContain("at least 18 years old");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("opens the home page from the logo on every screen size", () => {
    const onNavigate = vi.fn();
    render(
      <AuthPage
        view="login" token="" email="" theme="system" sessionNotice=""
        onNavigate={onNavigate} onThemeChange={vi.fn()} onSignedIn={vi.fn()}
      />,
    );
    const logos = screen.getAllByRole("button", { name: "FINWATCH home" });
    expect(logos).toHaveLength(2);
    logos.forEach((logo) => fireEvent.click(logo));
    expect(onNavigate.mock.calls).toEqual([["/"], ["/"]]);
  });

  it("requires a country before making an API request", async () => {
    const fetchMock = vi.fn();
    stubRegistrationFetch(fetchMock);
    renderAuth("register");

    await completeRegistrationForm();
    fireEvent.change(screen.getByLabelText("Country of residence"), { target: { value: "" } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    expect((await screen.findByRole("alert")).textContent).toContain("Select your country");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("lights up the agree button only after the policies are scrolled to the end", async () => {
    setTextLength(5000, 400);
    stubRegistrationFetch(vi.fn());
    renderAuth("register");
    const box = await screen.findByRole("checkbox") as HTMLInputElement;
    const create = screen.getByRole("button", { name: "Create account" }) as HTMLButtonElement;

    fireEvent.click(box);
    const agree = screen.getByRole("button", { name: "I agree" }) as HTMLButtonElement;
    const text = screen.getByRole("region", { name: "Terms of Service and Privacy Policy" });
    expect(document.activeElement).toBe(text);
    expect(screen.getByText("Safety measures in place", { exact: false })).toBeTruthy();
    fireEvent.click(agree);
    expect([agree.disabled, box.checked, create.disabled]).toEqual([true, false, true]);

    text.scrollTop = 2000;
    fireEvent.scroll(text);
    expect(agree.disabled).toBe(true);

    text.scrollTop = 4590;
    fireEvent.scroll(text);
    expect(agree.disabled).toBe(false);
    // Going back up to reread something does not take it away.
    text.scrollTop = 0;
    fireEvent.scroll(text);
    fireEvent.click(agree);
    expect([box.checked, create.disabled]).toEqual([true, false]);
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("does not agree when the policies are closed", async () => {
    stubRegistrationFetch(vi.fn());
    renderAuth("register");
    const box = await screen.findByRole("checkbox") as HTMLInputElement;
    fireEvent.click(box);
    fireEvent.click(screen.getByRole("button", { name: "Not now" }));
    fireEvent.click(box);
    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(box.checked).toBe(false);
  });

  it("requires explicit policy consent and matching passwords", async () => {
    const fetchMock = vi.fn();
    stubRegistrationFetch(fetchMock);
    renderAuth("register");

    await completeRegistrationForm();
    fireEvent.click(screen.getByRole("checkbox"));
    expect((screen.getByRole("checkbox") as HTMLInputElement).checked).toBe(false);
    expect((screen.getByRole("button", { name: "Create account" }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.submit(screen.getByRole("button", { name: "Create account" }).closest("form")!);
    expect((await screen.findByRole("alert")).textContent).toContain("Accept the Terms");
    expect(fetchMock).not.toHaveBeenCalled();

    agreeToPolicies();
    fireEvent.change(screen.getByLabelText("Confirm password"), { target: { value: "different-secure-passphrase-9" } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Passwords do not match.");
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
