import type { StatementLine } from "../utils/statement/lines";
import { ApiError, apiJson } from "./client";

/** The most lines the server takes at once. */
export const maxStatementLines = 500;

export type LineStatus = "NEW" | "IMPORTED" | "POSSIBLE_DUPLICATE";

export interface ChosenLine extends StatementLine {
  categoryId: string | null;
}

export interface ImportResult {
  imported: number;
  skipped: number;
  balance: string;
}

/** Asks which lines are recorded already. This saves nothing. */
export async function checkStatement(accountId: string, lines: StatementLine[]): Promise<LineStatus[]> {
  const { statuses } = await apiJson<{ statuses: LineStatus[] }>("/api/v1/statement-imports/check", {
    method: "POST",
    body: JSON.stringify({
      accountId,
      lines: lines.map(({ type, amount, occurredOn, source }) => ({ type, amount, occurredOn, source })),
    }),
  });
  if (!Array.isArray(statuses) || statuses.length !== lines.length) {
    throw new ApiError(502, "FINWATCH could not check this statement. Try again.");
  }
  return statuses;
}

/** Sending the same lines again is safe: the server recognises each one. */
export function importStatement(input: {
  accountId: string;
  currency: string;
  keepBalance: boolean;
  lines: ChosenLine[];
}): Promise<ImportResult> {
  return apiJson<ImportResult>("/api/v1/statement-imports", {
    method: "POST",
    body: JSON.stringify({
      ...input,
      lines: input.lines.map(({ type, amount, occurredOn, source, categoryId, description }) =>
        ({ type, amount, occurredOn, source, categoryId, description: description.trim() })),
    }),
  });
}
