import { ApiError, apiJson } from "./client";

/** Counts across everyone on FINWATCH. Never about one person. */
export interface PlatformActivity {
  people: number;
  accounts: number;
  savingsGoals: number;
  /** The last seven days, oldest first. */
  records: { date: string; count: number }[];
}

export async function getActivity(): Promise<PlatformActivity> {
  const activity = await apiJson<PlatformActivity>("/api/v1/activity");
  if (!Array.isArray(activity?.records) || activity.records.some((day) => typeof day.count !== "number")) {
    throw new ApiError(502, "FINWATCH returned invalid activity.");
  }
  return activity;
}
