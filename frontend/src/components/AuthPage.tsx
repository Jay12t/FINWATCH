import { useEffect, useState, type FormEvent } from "react";
import {
  getPasswordResetChallenge,
  invitationRequired,
  login,
  register,
  resendVerification,
  requestPasswordRecovery,
  resetPassword,
  verifyEmail,
  type CurrentUser,
} from "../api/authApi";
import { ApiError } from "../api/client";
import { passkeysSupported, signInWithPasskey } from "../api/passkeyApi";
import { BrandMark } from "./BrandMark";
import { Button } from "./Button";
import { CountrySelect } from "./CountrySelect";
import { Icon } from "./Icon";
import { PolicyAgreement } from "./PolicyAgreement";
import { TextField } from "./TextField";
import { ThemeControl, type ThemePreference } from "./ThemeControl";
import { withinPasswordByteLimit } from "../utils/money";

export type AuthView = "login" | "register" | "recovery" | "verify-email" | "reset-password";

const viewCopy: Record<AuthView, { title: string; description: string }> = {
  login: {
    title: "Welcome back",
    description: "Sign in to view the financial information you choose to track.",
  },
  register: {
    title: "Create your account",
    description: "It takes about a minute.",
  },
  recovery: {
    title: "Recover your password",
    description: "We’ll send recovery instructions if an eligible account exists.",
  },
  "verify-email": {
    title: "Check your email",
    description: "Enter the six-digit code we sent. It expires in one minute.",
  },
  "reset-password": {
    title: "Choose a new password",
    description: "Pick one you don’t use anywhere else.",
  },
};

interface AuthPageProps {
  view: AuthView;
  token: string;
  email: string;
  theme: ThemePreference;
  sessionNotice: string;
  onNavigate: (path: string) => void;
  onThemeChange: (theme: ThemePreference) => void;
  onSignedIn: (user: CurrentUser) => void;
  /** The server ends every session of the account once its password changes. */
  onPasswordReset?: () => void;
}

function messageFrom(error: unknown): string {
  if (error instanceof ApiError) return error.message;
  if (error instanceof Error) return error.message;
  return "FINWATCH could not complete the request. Try again.";
}

function latestEligibleBirthDate(): string {
  const date = new Date();
  date.setFullYear(date.getFullYear() - 18);
  return [
    date.getFullYear(),
    String(date.getMonth() + 1).padStart(2, "0"),
    String(date.getDate()).padStart(2, "0"),
  ].join("-");
}

export function AuthPage({
  view,
  token,
  email: initialEmail,
  theme,
  sessionNotice,
  onNavigate,
  onThemeChange,
  onSignedIn,
  onPasswordReset,
}: AuthPageProps) {
  const [firstName, setFirstName] = useState("");
  const [surname, setSurname] = useState("");
  const [email, setEmail] = useState(initialEmail);
  const [password, setPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [dateOfBirth, setDateOfBirth] = useState("");
  const [countryCode, setCountryCode] = useState("");
  const [inviteCode, setInviteCode] = useState("");
  /** "unknown" also shows the field, so that a failed check cannot lock out someone who has a code. */
  const [invitation, setInvitation] = useState<"checking" | "needed" | "not-needed" | "unknown">("checking");
  const [consentAccepted, setConsentAccepted] = useState(false);
  const [readingPolicies, setReadingPolicies] = useState(false);
  const [verificationCode, setVerificationCode] = useState("");
  const [securityAnswer, setSecurityAnswer] = useState("");
  const [securityQuestion, setSecurityQuestion] = useState("");
  const [error, setError] = useState("");
  const [success, setSuccess] = useState("");
  const [notice, setNotice] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [resendSeconds, setResendSeconds] = useState(
    view === "verify-email" && initialEmail ? 60 : 0,
  );
  const copy = viewCopy[view];

  useEffect(() => {
    if (resendSeconds <= 0) return;
    const timer = window.setTimeout(() => setResendSeconds((seconds) => seconds - 1), 1000);
    return () => window.clearTimeout(timer);
  }, [resendSeconds]);

  useEffect(() => {
    if (view !== "reset-password" || !token) return;
    let active = true;
    void getPasswordResetChallenge(token)
      .then((challenge) => {
        if (active) setSecurityQuestion(challenge.securityQuestion ?? "");
      })
      .catch((challengeError: unknown) => {
        if (active) setError(messageFrom(challengeError));
      });
    return () => {
      active = false;
    };
  }, [token, view]);

  useEffect(() => {
    if (view !== "register") return;
    let active = true;
    invitationRequired().then(
      (needed) => {
        if (active) setInvitation(needed ? "needed" : "not-needed");
      },
      () => {
        if (active) setInvitation("unknown");
      },
    );
    return () => {
      active = false;
    };
  }, [view]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setError("");
    setSuccess("");
    setNotice("");

    if ((view === "register" || view === "reset-password") && password.length < 8) {
      setError("Use a password with at least 8 characters.");
      return;
    }
    if ((view === "register" || view === "reset-password") && !withinPasswordByteLimit(password)) {
      setError("Password must not exceed 72 UTF-8 bytes.");
      return;
    }
    if (view === "register" && invitation === "needed" && !inviteCode.trim()) {
      setError("Enter your invitation code.");
      return;
    }
    if (view === "register" && !firstName.trim()) {
      setError("Enter your first name.");
      return;
    }
    if (view === "register" && !surname.trim()) {
      setError("Enter your surname.");
      return;
    }
    if (view === "register" && password !== confirmPassword) {
      setError("Passwords do not match.");
      return;
    }
    if (view === "register" && !dateOfBirth) {
      setError("Enter your date of birth to confirm you are at least 18.");
      return;
    }
    if (view === "register" && dateOfBirth > latestEligibleBirthDate()) {
      setError("You must be at least 18 years old to register.");
      return;
    }
    if (view === "register" && !countryCode) {
      setError("Select your country of residence.");
      return;
    }
    if (view === "register" && !consentAccepted) {
      setError("Accept the Terms of Service and acknowledge the Privacy Policy to continue.");
      return;
    }
    if (view === "login" && !password) {
      setError("Enter your password.");
      return;
    }
    if (view === "login" || view === "register" || view === "recovery") {
      if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim()) || email.trim().length > 254) {
        setError("Enter a valid email address.");
        return;
      }
    }
    if (view === "verify-email" && !token && !email.trim()) {
      setError("Enter the email address used to create your account.");
      return;
    }
    if (view === "verify-email" && !token && !/^\d{6}$/.test(verificationCode)) {
      setError("Enter the six-digit verification code.");
      return;
    }
    if (view === "reset-password" && !token) {
      setError("The password reset link is missing its token. Open the complete link from your email.");
      return;
    }

    setSubmitting(true);
    try {
      if (view === "login") {
        onSignedIn(await login(email.trim(), password));
      } else if (view === "register") {
        await register(
          `${firstName.trim()} ${surname.trim()}`,
          email.trim(),
          password,
          dateOfBirth,
          consentAccepted,
          consentAccepted,
          countryCode,
          inviteCode.trim(),
        );
        setPassword("");
        setConfirmPassword("");
        onNavigate(`/verify-email?email=${encodeURIComponent(email.trim())}`);
      } else if (view === "recovery") {
        const response = await requestPasswordRecovery(email.trim());
        setSuccess(response.message);
      } else if (view === "verify-email") {
        if (token) await verifyEmail(token);
        else await verifyEmail(email.trim(), verificationCode);
        setSuccess("Email verified. You can now sign in.");
      } else {
        await resetPassword(token, password, securityAnswer || undefined);
        onPasswordReset?.();
        setSuccess("Password updated. You can now sign in. For your safety, any passkeys were removed; add them again in Settings.");
        setPassword("");
        setSecurityAnswer("");
      }
    } catch (requestError) {
      setError(messageFrom(requestError));
    } finally {
      setSubmitting(false);
    }
  }

  async function usePasskey() {
    setError("");
    setSubmitting(true);
    try {
      onSignedIn(await signInWithPasskey());
    } catch (passkeyError) {
      setError(messageFrom(passkeyError));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <main className="auth-page">
      <section className="auth-aside" aria-label="FINWATCH">
        <button aria-label="FINWATCH home" className="auth-brand" type="button" onClick={() => onNavigate("/")}>
          <BrandMark />
          <span>FINWATCH<span className="brand-dot">.</span></span>
        </button>
        <div className="auth-aside-copy">
          <h1>Clarity begins with your own financial picture.</h1>
          <p>Keep the accounts you choose to track organized in one thoughtful workspace.</p>
        </div>
        <div className="auth-aside-note">
          <Icon name="shield" size={18} />
          <span>Manually added information only. No bank connection is implied.</span>
        </div>
      </section>

      <section className="auth-main" aria-labelledby="auth-title">
        <div className="auth-theme-slot">
          <ThemeControl theme={theme} onThemeChange={onThemeChange} />
        </div>
        <button aria-label="FINWATCH home" className="auth-mobile-brand" onClick={() => onNavigate("/")} type="button">
          <BrandMark />
          <span>FINWATCH<span className="brand-dot">.</span></span>
        </button>
        <div className="auth-card">
          {sessionNotice && <p className="auth-session-notice" role="status">{sessionNotice}</p>}
          <h2 id="auth-title">{copy.title}</h2>
          <p className="auth-description">{copy.description}</p>

          {success ? (
            <div className="auth-success" role="status">
              <span className="auth-feedback-icon"><Icon name="shield" size={18} /></span>
              <p>{success}</p>
              <Button type="button" onClick={() => onNavigate("/login")}>Go to sign in</Button>
            </div>
          ) : (
            <form className="auth-form" onSubmit={submit} noValidate>
              {notice && <p className="auth-inline-notice" role="status">{notice}</p>}
              {view === "register" && invitation === "needed" && (
                <p className="auth-inline-notice">
                  FINWATCH is in a small test, so you need an invitation. Things may change or break: keep your
                  own copy of anything important.
                </p>
              )}
              {view === "register" && (invitation === "needed" || invitation === "unknown") && (
                <TextField
                  autoCapitalize="characters"
                  autoComplete="off"
                  hint={invitation === "needed" ? "From the person who invited you." : "Only if you were given one."}
                  id="invite-code"
                  label="Invitation code"
                  maxLength={100}
                  onChange={(event) => setInviteCode(event.target.value)}
                  required={invitation === "needed"}
                  value={inviteCode}
                />
              )}
              {view === "register" && (
                <>
                  <TextField
                    autoComplete="given-name"
                    id="first-name"
                    label="First name"
                    maxLength={40}
                    onChange={(event) => setFirstName(event.target.value)}
                    required
                    value={firstName}
                  />
                  <TextField
                    autoComplete="family-name"
                    id="surname"
                    label="Surname"
                    maxLength={39}
                    onChange={(event) => setSurname(event.target.value)}
                    required
                    value={surname}
                  />
                </>
              )}
              {view === "register" && (
                <>
                  <TextField
                    autoComplete="bday"
                    id="date-of-birth"
                    label="Date of birth"
                    max={latestEligibleBirthDate()}
                    onChange={(event) => setDateOfBirth(event.target.value)}
                    required
                    type="date"
                    value={dateOfBirth}
                  />
                  <p className="field-hint">Your date of birth is required only to confirm you are at least 18.</p>
                  <CountrySelect id="country" onChange={setCountryCode} value={countryCode} />
                </>
              )}
              {(view === "login" || view === "register" || view === "recovery") && (
                <TextField
                  autoComplete="email"
                  id="email"
                  label="Email address"
                  maxLength={254}
                  onChange={(event) => setEmail(event.target.value)}
                  required
                  type="email"
                  value={email}
                />
              )}
              {(view === "login" || view === "register" || view === "reset-password") && (
                <TextField
                  autoComplete={view === "login" ? "current-password" : "new-password"}
                  id="password"
                  hint={view === "register" || view === "reset-password"
                    ? "At least 8 characters. A few words together work well."
                    : undefined}
                  label={view === "reset-password" ? "New password" : "Password"}
                  maxLength={1024}
                  minLength={view === "login" ? undefined : 8}
                  onChange={(event) => setPassword(event.target.value)}
                  required
                  type="password"
                  value={password}
                />
              )}
              {view === "register" && (
                <>
                  <TextField
                    autoComplete="new-password"
                    id="confirm-password"
                    label="Confirm password"
                    maxLength={1024}
                    onChange={(event) => setConfirmPassword(event.target.value)}
                    required
                    type="password"
                    value={confirmPassword}
                  />
                  <label className="auth-consent">
                    <input
                      checked={consentAccepted}
                      onChange={() => {
                        // Ticking it opens the policies; agreeing at the end of them is what ticks it.
                        if (consentAccepted) setConsentAccepted(false);
                        else setReadingPolicies(true);
                      }}
                      type="checkbox"
                    />
                    <span>
                      I agree to the <a href={import.meta.env.VITE_TERMS_URL || "/terms"} rel="noreferrer" target="_blank">Terms of Service</a>
                      {" "}and acknowledge the <a href={import.meta.env.VITE_PRIVACY_URL || "/privacy"} rel="noreferrer" target="_blank">Privacy Policy</a>.
                      Tick the box to read them.
                    </span>
                  </label>
                  {readingPolicies && (
                    <PolicyAgreement
                      onAgree={() => {
                        setConsentAccepted(true);
                        setReadingPolicies(false);
                      }}
                      onClose={() => setReadingPolicies(false)}
                    />
                  )}
                </>
              )}
              {view === "verify-email" && !token && (
                <>
                  <TextField
                    autoComplete="email"
                    id="verification-email"
                    label="Email address"
                    maxLength={254}
                    onChange={(event) => setEmail(event.target.value)}
                    required
                    type="email"
                    value={email}
                  />
                  <TextField
                    autoComplete="one-time-code"
                    id="verification-code"
                    inputMode="numeric"
                    label="Six-digit code"
                    maxLength={6}
                    onChange={(event) => setVerificationCode(event.target.value.replace(/\D/g, "").slice(0, 6))}
                    required
                    value={verificationCode}
                  />
                </>
              )}
              {view === "verify-email" && !token && !email.trim() && (
                <p className="field-error" role="alert">
                  Enter the email address used to create your account.
                </p>
              )}
              {view === "reset-password" && !token && (
                <p className="field-error" role="alert">
                  The password reset link is missing its token.
                </p>
              )}
              {view === "reset-password" && securityQuestion && (
                <TextField
                  autoComplete="off"
                  id="security-answer"
                  label={securityQuestion}
                  maxLength={200}
                  onChange={(event) => setSecurityAnswer(event.target.value)}
                  required
                  value={securityAnswer}
                />
              )}
              {error && <p className="form-error-message" role="alert">{error}</p>}
              <Button
                className="auth-submit"
                disabled={submitting
                  || (view === "register" && !consentAccepted)
                  || (view === "verify-email" && !token && !email.trim())
                  || (view === "reset-password" && !token)}
                type="submit"
              >
                {submitting ? "Please wait…" : submitLabel(view)}
              </Button>
              {view === "login" && passkeysSupported() && (
                <Button
                  className="auth-passkey"
                  disabled={submitting}
                  onClick={() => void usePasskey()}
                  type="button"
                  variant="secondary"
                >
                  <Icon name="key" size={17} /> Sign in with a passkey
                </Button>
              )}
            </form>
          )}

          {!success && (
            <nav className="auth-links" aria-label="Account options">
              {view === "verify-email" && !token && (
                <p>
                  <button
                    disabled={submitting || resendSeconds > 0 || !email.trim()}
                    onClick={() => {
                      setError("");
                      setNotice("");
                      setSubmitting(true);
                      void resendVerification(email.trim())
                        .then((response) => {
                          setNotice(response.message);
                          setResendSeconds(60);
                        })
                        .catch((resendError: unknown) => setError(messageFrom(resendError)))
                        .finally(() => setSubmitting(false));
                    }}
                    type="button"
                  >
                    {resendSeconds > 0 ? `Resend code in ${resendSeconds}s` : "Resend code"}
                  </button>
                </p>
              )}
              {view === "login" && (
                <>
                  <button type="button" onClick={() => onNavigate("/password-recovery")}>Forgot password?</button>
                  <p>New here? <button type="button" onClick={() => onNavigate("/register")}>Create an account</button></p>
                </>
              )}
              {view === "register" && (
                <p>Already have an account? <button type="button" onClick={() => onNavigate("/login")}>Sign in</button></p>
              )}
              {view === "recovery" && (
                <p><button type="button" onClick={() => onNavigate("/login")}>Back to sign in</button></p>
              )}
              {(view === "verify-email" || view === "reset-password") && (
                <p><button type="button" onClick={() => onNavigate("/login")}>Back to sign in</button></p>
              )}
            </nav>
          )}
        </div>
        <p className="auth-footer">Your financial information stays within your account.</p>
      </section>
    </main>
  );
}

function submitLabel(view: AuthView): string {
  switch (view) {
    case "login":
      return "Sign in";
    case "register":
      return "Create account";
    case "recovery":
      return "Send recovery instructions";
    case "verify-email":
      return "Verify email";
    case "reset-password":
      return "Update password";
  }
}
