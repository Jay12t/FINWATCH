import { ApiError, apiRequest } from "./client";

export type AccountType =
  | "BANK"
  | "MOBILE_MONEY"
  | "CASH_WALLET"
  | "SAVINGS"
  | "INVESTMENT"
  | "CRYPTOCURRENCY";

export type AccountClass = "ASSET" | "LIABILITY";
export type AccountStatus = "ACTIVE" | "INACTIVE" | "ARCHIVED";

export interface FinancialAccount {
  id: string;
  name: string;
  type: AccountType;
  accountClass: AccountClass;
  providerName: string | null;
  /** The only part of an account number FINWATCH keeps. */
  accountNumberLast4: string | null;
  currency: string;
  currentBalance: string;
  status: AccountStatus;
  includeInTracking: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface AccountDetailsInput {
  name: string;
  type: AccountType;
  accountClass: AccountClass;
  providerName: string;
  accountNumberLast4: string;
  currency: string;
}

export interface CreateAccountInput extends AccountDetailsInput {
  currentBalance: string;
  includeInTracking: boolean;
}

const accountTypeValues: readonly AccountType[] = [
  "BANK",
  "MOBILE_MONEY",
  "CASH_WALLET",
  "SAVINGS",
  "INVESTMENT",
  "CRYPTOCURRENCY",
];
const accountStatusValues: readonly AccountStatus[] = ["ACTIVE", "INACTIVE", "ARCHIVED"];

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null;
}

function isAccountType(value: unknown): value is AccountType {
  return typeof value === "string" && accountTypeValues.some((option) => option === value);
}

function isAccountClass(value: unknown): value is AccountClass {
  return value === "ASSET" || value === "LIABILITY";
}

function isAccountStatus(value: unknown): value is AccountStatus {
  return typeof value === "string" && accountStatusValues.some((option) => option === value);
}

function parseAccountResponse<T extends FinancialAccount | FinancialAccount[]>(body: string): T {
  let parsed: unknown;
  try {
    parsed = JSON.parse(body);
  } catch (error) {
    if (!(error instanceof SyntaxError)) throw error;
    throw new ApiError(502, "FINWATCH returned an invalid account response.");
  }

  const records = Array.isArray(parsed) ? parsed : [parsed];
  const balances = [...body.matchAll(
    /"currentBalance"\s*:\s*(-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?)/g,
  )].map((match) => match[1]);
  if (records.length !== balances.length) {
    throw new ApiError(502, "FINWATCH returned an incomplete account balance.");
  }

  const accounts = records.map((record, index): FinancialAccount => {
    if (!isRecord(record)
      || typeof record.id !== "string"
      || typeof record.name !== "string"
      || !isAccountType(record.type)
      || !isAccountClass(record.accountClass)
      || (record.providerName !== null && typeof record.providerName !== "string")
      || (record.accountNumberLast4 != null && typeof record.accountNumberLast4 !== "string")
      || typeof record.currency !== "string"
      || !isAccountStatus(record.status)
      || typeof record.includeInTracking !== "boolean"
      || typeof record.createdAt !== "string"
      || typeof record.updatedAt !== "string") {
      throw new ApiError(502, "FINWATCH returned an invalid account record.");
    }
    return {
      id: record.id,
      name: record.name,
      type: record.type,
      accountClass: record.accountClass,
      providerName: record.providerName,
      accountNumberLast4: record.accountNumberLast4 ?? null,
      currency: record.currency,
      currentBalance: balances[index],
      status: record.status,
      includeInTracking: record.includeInTracking,
      createdAt: record.createdAt,
      updatedAt: record.updatedAt,
    };
  });
  return (Array.isArray(parsed) ? accounts : accounts[0]) as T;
}

async function readAccount(response: Response): Promise<FinancialAccount> {
  return parseAccountResponse<FinancialAccount>(await response.text());
}

function serializeDecimal(value: string): string {
  if (!/^-?(?:0|[1-9]\d{0,15})(?:\.\d{1,8})?$/.test(value)) {
    throw new Error("Opening balance must be a decimal with up to 16 integer and 8 fractional digits.");
  }
  return value;
}

function serializeAccountPayload(
  input: AccountDetailsInput,
  amount?: string,
  includeInTracking?: boolean,
): string {
  const fields: Record<string, string | boolean | null> = {
    name: input.name,
    type: input.type,
    accountClass: input.accountClass,
    providerName: input.providerName || null,
    accountNumberLast4: input.accountNumberLast4 || null,
    currency: input.currency,
  };
  const entries = Object.entries(fields)
    .map(([key, value]) => `${JSON.stringify(key)}:${JSON.stringify(value)}`);
  if (amount !== undefined) entries.push(`"currentBalance":${serializeDecimal(amount)}`);
  if (includeInTracking !== undefined) entries.push(`"includeInTracking":${includeInTracking}`);
  return `{${entries.join(",")}}`;
}

export async function listAccounts(includeArchived = false): Promise<FinancialAccount[]> {
  const response = await apiRequest(`/api/v1/accounts?includeArchived=${includeArchived}`);
  return parseAccountResponse<FinancialAccount[]>(await response.text());
}

export async function createAccount(input: CreateAccountInput): Promise<FinancialAccount> {
  const body = serializeAccountPayload(input, input.currentBalance, input.includeInTracking);
  return readAccount(await apiRequest("/api/v1/accounts", { method: "POST", body }));
}

export async function updateAccount(
  accountId: string,
  input: AccountDetailsInput,
): Promise<FinancialAccount> {
  const body = serializeAccountPayload(input);
  return readAccount(await apiRequest(`/api/v1/accounts/${encodeURIComponent(accountId)}`, {
    method: "PUT",
    body,
  }));
}

export async function setAccountStatus(
  accountId: string,
  status: Exclude<AccountStatus, "ARCHIVED">,
): Promise<FinancialAccount> {
  const response = await apiRequest(`/api/v1/accounts/${encodeURIComponent(accountId)}/status`, {
    method: "PATCH",
    body: JSON.stringify({ status }),
  });
  return readAccount(response);
}

export async function setAccountTracking(
  accountId: string,
  includeInTracking: boolean,
): Promise<FinancialAccount> {
  const response = await apiRequest(`/api/v1/accounts/${encodeURIComponent(accountId)}/tracking`, {
    method: "PATCH",
    body: JSON.stringify({ includeInTracking }),
  });
  return readAccount(response);
}

export async function restoreAccount(accountId: string): Promise<FinancialAccount> {
  return readAccount(await apiRequest(`/api/v1/accounts/${encodeURIComponent(accountId)}/restore`, {
    method: "POST",
  }));
}

/** Takes the account out of lists and totals. Its balance and history are kept for a restore. */
export async function archiveAccount(accountId: string): Promise<void> {
  await apiRequest(`/api/v1/accounts/${encodeURIComponent(accountId)}`, { method: "DELETE" });
}
