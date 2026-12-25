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

function completeRegistrationForm() {
  fireEvent.change(screen.getByLabelText("Full name"), { target: { value: "Taylor Example" } });
  fireEvent.change(screen.getByLabelText("Email address"), { target: { value: "taylor@example.test" } });
  fireEvent.change(screen.getByLabelText("Date of birth"), { target: { value: "1990-01-01" } });
  fireEvent.change(screen.getByLabelText("Password"), { target: { value: "a-secure-passphrase-9" } });
  fireEvent.change(screen.getByLabelText("Confirm password"), { target: { value: "a-secure-passphrase-9" } });
  fireEvent.click(screen.getByRole("checkbox"));
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("authentication forms", () => {
  it("submits a login using the CSRF token and passes the authenticated user to the app", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response(
        '{"id":"user-1","tenantId":"tenant-1","email":"person@example.test","displayName":"Test User","role":"USER"}',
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
      });
    });
    const requestBody = String(fetchMock.mock.calls[1][1]?.body);
    expect(requestBody).toContain('"email":"person@example.test"');
  });

  it("reports disabled email delivery without pretending registration succeeded", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response('{"detail":"Email delivery is not configured."}', { status: 503 }));
    vi.stubGlobal("fetch", fetchMock);
    renderAuth("register");

    completeRegistrationForm();
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    expect((await screen.findByRole("alert")).textContent).toContain("Email delivery is not configured.");
    expect(screen.queryByRole("status")).toBeNull();
  });

  it("does not describe a rejected anonymous registration as an expired session", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-XSRF-TOKEN","token":"csrf"}', { status: 200 }))
      .mockResolvedValueOnce(new Response(null, { status: 401 }));
    vi.stubGlobal("fetch", fetchMock);
    renderAuth("register");

    completeRegistrationForm();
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
    vi.stubGlobal("fetch", fetchMock);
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
    completeRegistrationForm();
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    await waitFor(() => expect(onNavigate).toHaveBeenCalledWith(
      "/verify-email?email=taylor%40example.test",
    ));
    expect(String(fetchMock.mock.calls[1][1]?.body)).toContain('"dateOfBirth":"1990-01-01"');
    expect(String(fetchMock.mock.calls[1][1]?.body)).toContain('"termsAccepted":true');
    expect(String(fetchMock.mock.calls[1][1]?.body)).toContain('"privacyAccepted":true');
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
    vi.stubGlobal("fetch", fetchMock);
    renderAuth("register");

    fireEvent.change(screen.getByLabelText("Full name"), { target: { value: "Taylor Example" } });
    fireEvent.change(screen.getByLabelText("Email address"), { target: { value: "not-an-email" } });
    fireEvent.change(screen.getByLabelText("Date of birth"), { target: { value: "1990-01-01" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "short" } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    expect((await screen.findByRole("alert")).textContent).toContain("Use a password with at least 12 characters.");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("rejects underage registration before making an API request", async () => {
    const fetchMock = vi.fn();
    vi.stubGlobal("fetch", fetchMock);
    renderAuth("register");

    completeRegistrationForm();
    fireEvent.change(screen.getByLabelText("Date of birth"), { target: { value: "2010-01-01" } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    expect((await screen.findByRole("alert")).textContent).toContain("at least 18 years old");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("requires explicit policy consent and matching passwords", async () => {
    const fetchMock = vi.fn();
    vi.stubGlobal("fetch", fetchMock);
    renderAuth("register");

    completeRegistrationForm();
    fireEvent.click(screen.getByRole("checkbox"));
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Accept the Terms");
    expect(fetchMock).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole("checkbox"));
    fireEvent.change(screen.getByLabelText("Confirm password"), { target: { value: "different-secure-passphrase-9" } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Passwords do not match.");
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
