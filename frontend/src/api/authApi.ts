import { ApiError, apiJson } from "./client";

export interface CurrentUser {
  id: string;
  tenantId: string;
  email: string;
  displayName: string;
  role: string;
}

export interface AuthMessage {
  message: string;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null;
}

function parseCurrentUser(value: unknown): CurrentUser {
  if (!isRecord(value)
    || typeof value.id !== "string"
    || typeof value.tenantId !== "string"
    || typeof value.email !== "string"
    || typeof value.displayName !== "string"
    || typeof value.role !== "string") {
    throw new ApiError(502, "FINWATCH returned an invalid session response.");
  }
  return {
    id: value.id,
    tenantId: value.tenantId,
    email: value.email,
    displayName: value.displayName,
    role: value.role,
  };
}

async function parseAuthMessage(request: Promise<unknown>): Promise<AuthMessage> {
  const value = await request;
  if (!isRecord(value) || typeof value.message !== "string") {
    throw new ApiError(502, "FINWATCH returned an invalid response.");
  }
  return { message: value.message };
}

export async function getCurrentUser(): Promise<CurrentUser> {
  return parseCurrentUser(await apiJson<unknown>("/api/v1/auth/me"));
}

export async function login(email: string, password: string): Promise<CurrentUser> {
  return parseCurrentUser(await apiJson<unknown>("/api/v1/auth/login", {
    method: "POST",
    body: JSON.stringify({ email, password }),
  }));
}

export function logout(): Promise<void> {
  return apiJson<void>("/api/v1/auth/logout", { method: "POST" });
}

export function register(
  displayName: string,
  email: string,
  password: string,
  dateOfBirth: string,
  termsAccepted: boolean,
  privacyAccepted: boolean,
): Promise<AuthMessage> {
  return parseAuthMessage(apiJson<unknown>("/api/v1/auth/register", {
    method: "POST",
    body: JSON.stringify({
      displayName,
      email,
      password,
      dateOfBirth,
      termsAccepted,
      privacyAccepted,
    }),
  }));
}

export function resendVerification(email: string): Promise<AuthMessage> {
  return parseAuthMessage(apiJson<unknown>("/api/v1/auth/verification-resend", {
    method: "POST",
    body: JSON.stringify({ email }),
  }));
}

export function verifyEmail(token: string): Promise<void>;
export function verifyEmail(email: string, code: string): Promise<void>;
export function verifyEmail(tokenOrEmail: string, code?: string): Promise<void> {
  return apiJson<void>("/api/v1/auth/verify-email", {
    method: "POST",
    body: JSON.stringify(code === undefined
      ? { token: tokenOrEmail }
      : { email: tokenOrEmail, code }),
  });
}

export function requestPasswordRecovery(email: string): Promise<AuthMessage> {
  return parseAuthMessage(apiJson<unknown>("/api/v1/auth/password-recovery", {
    method: "POST",
    body: JSON.stringify({ email }),
  }));
}

export function getPasswordResetChallenge(token: string): Promise<{ securityQuestion: string | null }> {
  return apiJson("/api/v1/auth/password-reset/challenge", {
    method: "POST",
    body: JSON.stringify({ token }),
  });
}

export function resetPassword(
  token: string,
  newPassword: string,
  securityAnswer?: string,
): Promise<void> {
  return apiJson<void>("/api/v1/auth/password-reset", {
    method: "POST",
    body: JSON.stringify({ token, newPassword, securityAnswer }),
  });
}

export function saveSecurityQuestion(questionId: string, answer: string): Promise<void> {
  return apiJson<void>("/api/v1/auth/security-question", {
    method: "POST",
    body: JSON.stringify({ questionId, answer }),
  });
}

export function getOnboardingStatus(): Promise<{
  countryCode: string | null;
  profileComplete: boolean;
  identityVerificationStatus: string;
  securityQuestionConfigured: boolean;
}> {
  return apiJson("/api/v1/onboarding");
}

export function saveCountryOfResidence(countryCode: string): Promise<void> {
  return apiJson<void>("/api/v1/onboarding/profile", {
    method: "PUT",
    body: JSON.stringify({ countryCode }),
  });
}
