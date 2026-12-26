import { ApiError, apiJson } from "./client";

export type SavingsGoalStatus = "ACTIVE" | "PAUSED" | "COMPLETED" | "CANCELLED";

/** Amounts and percentages are calculated by the server and stay decimal strings. */
export interface SavingsGoal {
  id: string;
  name: string;
  description: string | null;
  status: SavingsGoalStatus;
  currency: string;
  targetAmount: string;
  savedAmount: string;
  contributedAmount: string;
  withdrawnAmount: string;
  remainingAmount: string;
  percentComplete: string;
  targetDate: string;
  daysRemaining: number;
  suggestedMonthlyContribution: string | null;
  fundingAccountId: string;
  fundingAccountName: string;
  completedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface SavingsOverview {
  goals: SavingsGoal[];
  totals: { currency: string; savedAmount: string; remainingAmount: string }[];
}

export interface SavingsMovement {
  transactionId: string;
  kind: "CONTRIBUTION" | "WITHDRAWAL";
  amount: string;
  currency: string;
  accountId: string;
  accountName: string;
  occurredOn: string;
  postedAt: string;
}

export interface SavingsMovementPage {
  items: SavingsMovement[];
  page: number;
  size: number;
  totalItems: number;
}

export interface SavingsGoalInput {
  name: string;
  description: string | null;
  targetAmount: string;
  targetDate: string;
  fundingAccountId: string;
}

export interface MoveMoneyInput {
  accountId: string;
  amount: string;
  currency: string;
  occurredOn: string;
}

const base = "/api/v1/savings-goals";

function goalPath(goalId: string): string {
  return `${base}/${encodeURIComponent(goalId)}`;
}

function validGoal(goal: SavingsGoal): SavingsGoal {
  if (typeof goal?.id !== "string"
    || [goal.targetAmount, goal.savedAmount, goal.remainingAmount, goal.percentComplete]
      .some((value) => typeof value !== "string")) {
    throw new ApiError(502, "FINWATCH returned an invalid savings goal.");
  }
  return goal;
}

export async function getSavingsOverview(): Promise<SavingsOverview> {
  const overview = await apiJson<SavingsOverview>(base);
  if (!Array.isArray(overview?.goals) || !Array.isArray(overview.totals)) {
    throw new ApiError(502, "FINWATCH returned an invalid savings overview.");
  }
  overview.goals.forEach(validGoal);
  return overview;
}

export async function getSavingsGoal(goalId: string): Promise<SavingsGoal> {
  return validGoal(await apiJson<SavingsGoal>(goalPath(goalId)));
}

export function listSavingsMovements(goalId: string, page: number, size: number): Promise<SavingsMovementPage> {
  return apiJson<SavingsMovementPage>(`${goalPath(goalId)}/movements?page=${page}&size=${size}`);
}

export async function createSavingsGoal(
  input: SavingsGoalInput & { currency: string },
  idempotencyKey: string,
): Promise<SavingsGoal> {
  return validGoal(await apiJson<SavingsGoal>(base, {
    method: "POST",
    headers: { "Idempotency-Key": idempotencyKey },
    body: JSON.stringify(input),
  }));
}

export async function updateSavingsGoal(goalId: string, input: SavingsGoalInput): Promise<SavingsGoal> {
  return validGoal(await apiJson<SavingsGoal>(goalPath(goalId), {
    method: "PUT",
    body: JSON.stringify(input),
  }));
}

export async function setSavingsGoalStatus(goalId: string, status: SavingsGoalStatus): Promise<SavingsGoal> {
  return validGoal(await apiJson<SavingsGoal>(`${goalPath(goalId)}/status`, {
    method: "PATCH",
    body: JSON.stringify({ status }),
  }));
}

export async function moveSavings(
  goalId: string,
  direction: "contributions" | "withdrawals",
  input: MoveMoneyInput,
  idempotencyKey: string,
): Promise<SavingsGoal> {
  return validGoal(await apiJson<SavingsGoal>(`${goalPath(goalId)}/${direction}`, {
    method: "POST",
    headers: { "Idempotency-Key": idempotencyKey },
    body: JSON.stringify(input),
  }));
}
