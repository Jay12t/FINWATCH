import { ApiError, apiJson } from "./client";

/** `amount` stays a decimal string because JavaScript numbers would lose precision. */
export interface Transfer {
  id: string;
  sourceAccountId: string;
  sourceAccountName: string;
  destinationAccountId: string;
  destinationAccountName: string;
  amount: string;
  currency: string;
  description: string;
  reference: string | null;
  occurredOn: string;
  postedAt: string;
}

export interface TransferHistory {
  items: Transfer[];
  page: number;
  size: number;
  totalItems: number;
}

export interface TransferInput {
  sourceAccountId: string;
  destinationAccountId: string;
  amount: string;
  currency: string;
  description: string;
  reference: string;
  occurredOn: string;
}

export async function listTransfers(page: number, size: number): Promise<TransferHistory> {
  const history = await apiJson<TransferHistory>(`/api/v1/transfers?page=${page}&size=${size}`);
  if (!Array.isArray(history?.items) || history.items.some((item) => typeof item.amount !== "string")) {
    throw new ApiError(502, "FINWATCH returned an invalid transfer history.");
  }
  return history;
}

export function getTransfer(id: string): Promise<Transfer> {
  return apiJson(`/api/v1/transfers/${encodeURIComponent(id)}`);
}

export function createTransfer(input: TransferInput, idempotencyKey: string): Promise<Transfer> {
  return apiJson("/api/v1/transfers", {
    method: "POST",
    headers: { "Idempotency-Key": idempotencyKey },
    body: JSON.stringify(input),
  });
}
