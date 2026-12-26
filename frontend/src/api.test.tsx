import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError, apiJson, apiRequest } from "./api/client";

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("credentialed API requests", () => {
  it("uses the session cookie on reads without sending tenant identifiers", async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response('{"ok":true}', {
      status: 200,
      headers: { "Content-Type": "application/json" },
    }));
    vi.stubGlobal("fetch", fetchMock);

    await expect(apiJson<{ ok: boolean }>("/api/v1/auth/me")).resolves.toEqual({ ok: true });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(String(url)).toContain("/api/v1/auth/me");
    expect(init?.credentials).toBe("include");
    expect(init?.method).toBe("GET");
    expect(JSON.stringify(init?.body ?? "")).not.toContain("tenantId");
  });

  it("loads the CSRF token before mutations and includes it with the session cookie", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response('{"headerName":"X-CSRF-TOKEN","token":"csrf-value"}', {
        status: 200,
        headers: { "Content-Type": "application/json" },
      }))
      .mockResolvedValueOnce(new Response('{"id":"user-1","tenantId":"tenant-1","email":"a@example.test","displayName":"A User","role":"USER"}', {
        status: 200,
        headers: { "Content-Type": "application/json" },
      }));
    vi.stubGlobal("fetch", fetchMock);

    await apiRequest("/api/v1/auth/logout", { method: "POST" });

    expect(fetchMock).toHaveBeenCalledTimes(2);
    const [csrfUrl, csrfInit] = fetchMock.mock.calls[0];
    expect(String(csrfUrl)).toContain("/api/v1/auth/csrf");
    expect(csrfInit?.credentials).toBe("include");
    const [, mutationInit] = fetchMock.mock.calls[1];
    const headers = new Headers(mutationInit?.headers);
    expect(headers.get("X-CSRF-TOKEN")).toBe("csrf-value");
    expect(mutationInit?.credentials).toBe("include");
  });

  it("surfaces API validation details as errors", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(
      '{"detail":"The account name is required."}',
      { status: 400, headers: { "Content-Type": "application/problem+json" } },
    )));

    await expect(apiRequest("/api/v1/accounts")).rejects.toMatchObject({
      status: 400,
      message: "The account name is required.",
    } satisfies Partial<ApiError>);
  });
});
