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
  /** The company that would read the data for FINWATCH. */
  providerName?: string | null;
}

export interface ConnectableCountry {
  code: string;
  name: string;
  institutions: number;
  /** How many of them work today. */
  connectable: number;
}

/** How the institution's balance compares with FINWATCH's, including money set aside in savings goals. */
export type Reconciliation = "AGREES" | "WAITING" | "DIFFERENT" | "UNKNOWN";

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
  finwatchBalance?: string | null;
  setAside?: string | null;
  /** The institution's balance less FINWATCH's. */
  difference?: string | null;
  reconciliation?: Reconciliation | null;
  waitingForReview?: number;
}

export interface Connection {
  id: string;
  countryCode?: string;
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

/** @param countryCode empty for the person's own country */
export async function listInstitutions(countryCode = ""): Promise<ConnectableInstitution[]> {
  const institutions = await apiJson<unknown>(
    `${base}/institutions${countryCode ? `?country=${encodeURIComponent(countryCode)}` : ""}`,
  );
  if (!Array.isArray(institutions)) throw new ApiError(502, "FINWATCH returned an invalid list of institutions.");
  return institutions as ConnectableInstitution[];
}

export async function listConnectableCountries(): Promise<ConnectableCountry[]> {
  const countries = await apiJson<unknown>(`${base}/countries`);
  if (!Array.isArray(countries)) throw new ApiError(502, "FINWATCH returned an invalid list of countries.");
  return countries as ConnectableCountry[];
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
  institutionCode: string, scopes: Permission[], policyVersion: string, countryCode = "",
): Promise<string> {
  const { authorizationPage } = await apiJson<{ authorizationPage: string | null }>(base, {
    method: "POST",
    body: JSON.stringify({ institutionCode, scopes, policyVersion, countryCode: countryCode || undefined }),
  });
  // Some providers open a window instead. FINWATCH has no page for that yet.
  if (!authorizationPage) throw new ApiError(502, "FINWATCH cannot open this institution's page yet.");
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

/** @param joinTo from a chosen account to the FINWATCH account that already stands for it */
export function chooseAccounts(
  connectionId: string, accountIds: string[], joinTo: Record<string, string> = {},
): Promise<Connection> {
  return apiJson(`${base}/${encodeURIComponent(connectionId)}/accounts`, {
    method: "PUT",
    body: JSON.stringify({ accountIds, joinTo }),
  });
}

export function updateConnection(connectionId: string): Promise<Connection> {
  return apiJson(`${base}/${encodeURIComponent(connectionId)}/update`, { method: "POST" });
}

export function disconnect(connectionId: string): Promise<void> {
  return apiJson(`${base}/${encodeURIComponent(connectionId)}`, { method: "DELETE" });
}

export type ReviewReason =
  | "POSSIBLE_DUPLICATE"
  | "POSSIBLE_TRANSFER"
  | "POSSIBLE_REVERSAL"
  | "CHANGED"
  | "WITHDRAWN";

/** CONFIRM: the suggestion is right. SEPARATE: it is something of its own, or the record stays. IGNORE: leave it out. */
export type Decision = "CONFIRM" | "SEPARATE" | "IGNORE";

/** Money out is negative. */
export interface ReviewItem {
  id: string;
  accountId: string;
  amount: string;
  occurredOn: string;
  description: string | null;
}

/** A payment an institution reported that counts nowhere until the person decides. */
export interface Review extends ReviewItem {
  reason: ReviewReason;
  currency: string;
  otherLine: ReviewItem | null;
  record: ReviewItem | null;
}

/** Both sides of a possible transfer wait, but they are one question. */
export async function listReviews(): Promise<Review[]> {
  const reviews = await apiJson<unknown>(`${base}/review`);
  if (!Array.isArray(reviews)) throw new ApiError(502, "FINWATCH returned an invalid list of payments.");
  return (reviews as Review[]).filter((review, index, all) => !all.slice(0, index)
    .some((earlier) => earlier.otherLine?.id === review.id && review.otherLine?.id === earlier.id));
}

export function decideReview(reviewId: string, decision: Decision): Promise<void> {
  return apiJson(`${base}/review/${encodeURIComponent(reviewId)}`, {
    method: "POST",
    body: JSON.stringify({ decision }),
  });
}
