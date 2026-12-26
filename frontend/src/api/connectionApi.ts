import type { AccountType } from "./accountApi";
import { ApiError, apiJson } from "./client";

export type Permission = "READ_ACCOUNTS" | "READ_BALANCES" | "READ_TRANSACTIONS";

export type IntegrationStatus =
  | "REGISTERED"
  | "IN_DEVELOPMENT"
  | "SANDBOX_AVAILABLE"
  | "PENDING_APPROVAL"
  | "ACTIVE"
  | "TEMPORARILY_UNAVAILABLE";

export interface ConnectableInstitution {
  code: string;
  name: string;
  kind: "BANK" | "MOBILE_MONEY";
  /** Only ACTIVE can be connected. */
  status: IntegrationStatus;
  scopes: Permission[];
}

export interface LinkedAccount {
  id: string;
  name: string;
  type: AccountType;
  accountNumberLast4: string | null;
  currency: string;
  chosen: boolean;
  /** The FINWATCH account that follows it, once it has been read. */
  financialAccountId: string | null;
  reportedBalance: string | null;
  availableBalance: string | null;
  balanceAsOf: string | null;
}

export interface Connection {
  id: string;
  institutionCode: string;
  institutionName: string;
  status: "ACTIVE" | "NEEDS_RECONNECTING";
  scopes: Permission[];
  permissionEndsAt: string;
  updateWaiting: boolean;
  lastSyncedAt: string | null;
  lastError: string | null;
  accounts: LinkedAccount[];
}

export interface ConsentTerms {
  policyVersion: string;
  lifetimeDays: number;
}

const base = "/api/v1/connections";

export async function listInstitutions(): Promise<ConnectableInstitution[]> {
  const institutions = await apiJson<unknown>(`${base}/institutions`);
  if (!Array.isArray(institutions)) throw new ApiError(502, "FINWATCH returned an invalid list of institutions.");
  return institutions as ConnectableInstitution[];
}

export async function listConnections(): Promise<Connection[]> {
  const connections = await apiJson<unknown>(base);
  if (!Array.isArray(connections)) throw new ApiError(502, "FINWATCH returned an invalid list of connections.");
  return connections as Connection[];
}

/** The policy the person has to be shown, and how long a permission lasts. */
export async function getConsentTerms(): Promise<ConsentTerms> {
  const answer = await apiJson<{
    policyVersion: string;
    purposes: { purpose: string; lifetimeDays: number }[];
  }>("/api/v1/consents/purposes");
  const purpose = answer.purposes.find((item) => item.purpose === "FINANCIAL_DATA_ACCESS");
  if (!purpose) throw new ApiError(502, "FINWATCH returned invalid permission terms.");
  return { policyVersion: answer.policyVersion, lifetimeDays: purpose.lifetimeDays };
}

/** Returns the institution's own page, where the person signs in and approves. */
export async function startConnection(
  institutionCode: string, scopes: Permission[], policyVersion: string,
): Promise<string> {
  const { authorizationPage } = await apiJson<{ authorizationPage: string }>(base, {
    method: "POST",
    body: JSON.stringify({ institutionCode, scopes, policyVersion }),
  });
  return authorizationPage;
}

/** What the institution sent back in the address. It is not stored anywhere in the browser. */
export interface Approval {
  state: string;
  code: string | null;
  issuer: string | null;
}

export function finishConnection(approval: Approval): Promise<Connection> {
  return apiJson(`${base}/authorization`, { method: "POST", body: JSON.stringify(approval) });
}

export function chooseAccounts(connectionId: string, accountIds: string[]): Promise<Connection> {
  return apiJson(`${base}/${encodeURIComponent(connectionId)}/accounts`, {
    method: "PUT",
    body: JSON.stringify({ accountIds }),
  });
}

export function updateConnection(connectionId: string): Promise<Connection> {
  return apiJson(`${base}/${encodeURIComponent(connectionId)}/update`, { method: "POST" });
}

export function disconnect(connectionId: string): Promise<void> {
  return apiJson(`${base}/${encodeURIComponent(connectionId)}`, { method: "DELETE" });
}
