import { ApiError, apiJson, apiRequest } from "./client";

export type EntryType = "INCOME" | "EXPENSE";
export type TransactionType = EntryType | "TRANSFER" | "REVERSAL" | "BALANCE_ADJUSTMENT" | "OPENING_BALANCE";

/** Amounts stay decimal strings because JavaScript numbers would lose precision. */
export interface Transaction {
  id: string;
  type: TransactionType;
  direction: "IN" | "OUT";
  description: string;
  amount: string;
  currency: string;
  accountId: string;
  accountName: string;
  categoryId: string | null;
  categoryName: string | null;
  occurredOn: string;
  postedAt: string;
  reversalOfTransactionId: string | null;
  reversedByTransactionId: string | null;
  reversible: boolean;
}

export interface TransactionHistory {
  items: Transaction[];
  page: number;
  size: number;
  totalItems: number;
}

export interface TransactionCategory {
  id: string;
  name: string;
  kind: EntryType;
}

export interface TransactionInput {
  type: EntryType;
  accountId: string;
  amount: string;
  currency: string;
  categoryId: string | null;
  description: string;
  occurredOn: string;
}

export interface HistoryQuery {
  accountId: string;
  type: TransactionType | "";
  page: number;
  size: number;
  /** Inclusive dates. */
  from?: string;
  to?: string;
  /** Leaves out accounts that are excluded from tracking. */
  trackedOnly?: boolean;
}

/** One key per submission. Works on plain HTTP too, where crypto.randomUUID is unavailable. */
export function newIdempotencyKey(): string {
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) =>
    byte.toString(16).padStart(2, "0")).join("");
}

export async function listTransactions(query: HistoryQuery): Promise<TransactionHistory> {
  const parameters = new URLSearchParams({ page: String(query.page), size: String(query.size) });
  if (query.accountId) parameters.set("accountId", query.accountId);
  if (query.type) parameters.set("type", query.type);
  if (query.from) parameters.set("from", query.from);
  if (query.to) parameters.set("to", query.to);
  if (query.trackedOnly) parameters.set("trackedOnly", "true");
  const history = await apiJson<TransactionHistory>(`/api/v1/transactions?${parameters}`);
  if (!Array.isArray(history?.items) || history.items.some((item) => typeof item.amount !== "string")) {
    throw new ApiError(502, "FINWATCH returned an invalid transaction history.");
  }
  return history;
}

export function recordTransaction(input: TransactionInput, idempotencyKey: string): Promise<Transaction> {
  return apiJson<Transaction>("/api/v1/transactions", {
    method: "POST",
    headers: { "Idempotency-Key": idempotencyKey },
    body: JSON.stringify(input),
  });
}

export function reverseTransaction(transactionId: string, idempotencyKey: string): Promise<Transaction> {
  return apiJson<Transaction>(`/api/v1/transactions/${encodeURIComponent(transactionId)}/reversal`, {
    method: "POST",
    headers: { "Idempotency-Key": idempotencyKey },
  });
}

export function listCategories(): Promise<TransactionCategory[]> {
  return apiJson<TransactionCategory[]>("/api/v1/transaction-categories");
}

export function createCategory(kind: EntryType, name: string): Promise<TransactionCategory> {
  return apiJson<TransactionCategory>("/api/v1/transaction-categories", {
    method: "POST",
    body: JSON.stringify({ kind, name }),
  });
}

export async function removeCategory(categoryId: string): Promise<void> {
  await apiRequest(`/api/v1/transaction-categories/${encodeURIComponent(categoryId)}`, { method: "DELETE" });
}
