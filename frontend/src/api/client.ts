const configuredApiBase = import.meta.env.VITE_API_BASE_URL;
const apiBase = (configuredApiBase ?? (import.meta.env.DEV ? "http://localhost:8080" : ""))
  .replace(/\/+$/, "");

export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message);
    this.name = "ApiError";
  }
}

const publicAuthPaths = new Set([
  "/api/v1/auth/csrf",
  "/api/v1/auth/register",
  "/api/v1/auth/login",
  "/api/v1/auth/passkeys/sign-in/options",
  "/api/v1/auth/passkeys/sign-in",
  "/api/v1/auth/verify-email",
  "/api/v1/auth/verification-resend",
  "/api/v1/auth/password-recovery",
  "/api/v1/auth/password-reset",
  "/api/v1/auth/password-reset/challenge",
]);

async function requestFailed(response: Response, path: string): Promise<ApiError> {
  const body = await response.text();
  if (body) {
    try {
      const problem: unknown = JSON.parse(body);
      if (typeof problem === "object" && problem !== null && "detail" in problem) {
        const detail = problem.detail;
        if (typeof detail === "string" && detail.trim()) {
          return new ApiError(response.status, detail);
        }
      }
    } catch (error) {
      if (!(error instanceof SyntaxError)) throw error;
    }
  }

  if (response.status >= 500) {
    return new ApiError(response.status, "FINWATCH could not complete the request. Try again later.");
  }
  if (response.status === 401) {
    if (publicAuthPaths.has(path)) {
      return new ApiError(response.status, "This authentication request was rejected. Refresh and try again.");
    }
    return new ApiError(response.status, "Your session has ended. Sign in again to continue.");
  }
  if (response.status === 403) {
    return new ApiError(response.status, "This request was not allowed. Refresh and try again.");
  }
  if (response.status === 409) {
    return new ApiError(response.status, "This change conflicts with existing financial records.");
  }
  if (response.status === 400) {
    return new ApiError(response.status, "Check the information and try again.");
  }
  return new ApiError(response.status, `Request failed (${response.status}).`);
}

async function fetchResponse(input: RequestInfo | URL, init: RequestInit): Promise<Response> {
  try {
    return await fetch(input, init);
  } catch (error) {
    if (error instanceof TypeError) {
      throw new ApiError(0, "FINWATCH could not be reached. Check your connection and try again.");
    }
    throw error;
  }
}

export async function apiRequest(path: string, init: RequestInit = {}): Promise<Response> {
  const method = (init.method ?? "GET").toUpperCase();
  const headers = new Headers(init.headers);
  headers.set("Accept", "application/json");
  if (init.body !== undefined && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }

  if (!["GET", "HEAD", "OPTIONS"].includes(method)) {
    const csrfResponse = await fetchResponse(`${apiBase}/api/v1/auth/csrf`, {
      credentials: "include",
      headers: { Accept: "application/json" },
    });
    if (!csrfResponse.ok) throw await requestFailed(csrfResponse, "/api/v1/auth/csrf");

    const csrf = await csrfResponse.json() as { headerName?: unknown; token?: unknown };
    if (typeof csrf.headerName !== "string" || typeof csrf.token !== "string") {
      throw new ApiError(502, "FINWATCH returned an invalid security token. Refresh and try again.");
    }
    headers.set(csrf.headerName, csrf.token);
  }

  const response = await fetchResponse(`${apiBase}${path}`, {
    ...init,
    method,
    headers,
    credentials: "include",
  });
  if (!response.ok) throw await requestFailed(response, path);
  return response;
}

export async function apiJson<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await apiRequest(path, init);
  if (response.status === 204) return undefined as T;
  return await response.json() as T;
}
