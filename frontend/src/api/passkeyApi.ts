import { parseCurrentUser, type CurrentUser } from "./authApi";
import { ApiError, apiJson } from "./client";

const root = "/api/v1/auth/passkeys";

export interface Passkey {
  id: string;
  name: string;
  /** Kept by the device's maker too, such as in iCloud Keychain. */
  synced: boolean;
  createdAt: string;
  lastUsedAt: string | null;
}

interface Descriptor {
  id: string;
  transports?: AuthenticatorTransport[] | null;
}

interface CreationOptions {
  challenge: string;
  rp: { id: string; name: string };
  user: { id: string; name: string; displayName: string };
  pubKeyCredParams: PublicKeyCredentialParameters[];
  timeout?: number;
  excludeCredentials?: Descriptor[];
}

interface RequestOptions {
  challenge: string;
  rpId: string;
  timeout?: number;
}

/** Browsers offer passkeys only over HTTPS, or on the computer FINWATCH runs on. */
export function passkeysSupported(): boolean {
  return typeof window.PublicKeyCredential === "function" && Boolean(navigator.credentials);
}

export function listPasskeys(): Promise<Passkey[]> {
  return apiJson(root);
}

export function removePasskey(id: string): Promise<void> {
  return apiJson(`${root}/${encodeURIComponent(id)}`, { method: "DELETE" });
}

export async function addPasskey(name: string, password: string): Promise<void> {
  const options = await apiJson<CreationOptions>(`${root}/options`, {
    method: "POST",
    body: JSON.stringify({ password }),
  });
  requireDomain(options.rp.id);
  const created = await ask(() => navigator.credentials.create({
    publicKey: {
      challenge: toBytes(options.challenge),
      rp: options.rp,
      user: { ...options.user, id: toBytes(options.user.id) },
      pubKeyCredParams: options.pubKeyCredParams,
      timeout: options.timeout,
      attestation: "none",
      authenticatorSelection: { residentKey: "required", requireResidentKey: true, userVerification: "required" },
      excludeCredentials: options.excludeCredentials?.map((item) => ({
        type: "public-key" as const,
        id: toBytes(item.id),
        ...(item.transports?.length ? { transports: item.transports } : {}),
      })),
    },
  }));
  const response = created.response as AuthenticatorAttestationResponse;
  await apiJson<void>(root, {
    method: "POST",
    body: JSON.stringify({
      name,
      credential: {
        ...identity(created),
        response: {
          clientDataJSON: toText(response.clientDataJSON),
          attestationObject: toText(response.attestationObject),
          transports: response.getTransports?.() ?? [],
        },
      },
    }),
  }).catch(asUserProblem);
}

export async function signInWithPasskey(): Promise<CurrentUser> {
  const options = await apiJson<RequestOptions>(`${root}/sign-in/options`, { method: "POST" });
  requireDomain(options.rpId);
  const answer = await ask(() => navigator.credentials.get({
    publicKey: {
      challenge: toBytes(options.challenge),
      rpId: options.rpId,
      timeout: options.timeout,
      userVerification: "required",
    },
  }));
  const response = answer.response as AuthenticatorAssertionResponse;
  return parseCurrentUser(await apiJson<unknown>(`${root}/sign-in`, {
    method: "POST",
    body: JSON.stringify({
      credential: {
        ...identity(answer),
        response: {
          clientDataJSON: toText(response.clientDataJSON),
          authenticatorData: toText(response.authenticatorData),
          signature: toText(response.signature),
          userHandle: response.userHandle ? toText(response.userHandle) : null,
        },
      },
    }),
  }));
}

async function ask(prompt: () => Promise<Credential | null>): Promise<PublicKeyCredential> {
  let credential: Credential | null;
  try {
    credential = await prompt();
  } catch (error) {
    const name = error instanceof DOMException || error instanceof Error ? error.name : "";
    // Browsers do not say whether the person cancelled, waited too long or has no passkey.
    if (name === "NotAllowedError" || name === "AbortError") {
      throw new Error("No passkey was used. Try again when you are ready.");
    }
    if (name === "InvalidStateError") throw new Error("This device already has a passkey for your account.");
    throw new Error("This device could not use a passkey. Use your password instead.");
  }
  if (!credential) throw new Error("No passkey was used. Try again when you are ready.");
  return credential as PublicKeyCredential;
}

function requireDomain(domain: string) {
  const host = window.location.hostname;
  if (host !== domain && !host.endsWith(`.${domain}`)) {
    throw new Error(`Passkeys work only at ${domain}. Use your password here.`);
  }
}

function identity(credential: PublicKeyCredential) {
  return {
    id: credential.id,
    rawId: toText(credential.rawId),
    type: credential.type,
    clientExtensionResults: {},
  };
}

function asUserProblem(error: unknown): never {
  if (error instanceof ApiError && error.status === 400) {
    throw new Error("The passkey could not be saved. If your device now lists one for FINWATCH, delete it there and try again.");
  }
  throw error;
}

function toBytes(text: string): Uint8Array<ArrayBuffer> {
  const binary = atob(text.replace(/-/g, "+").replace(/_/g, "/"));
  const bytes = new Uint8Array(binary.length);
  for (let index = 0; index < binary.length; index += 1) bytes[index] = binary.charCodeAt(index);
  return bytes;
}

function toText(buffer: ArrayBuffer): string {
  let binary = "";
  for (const byte of new Uint8Array(buffer)) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
