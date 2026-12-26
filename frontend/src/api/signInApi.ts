import { ApiError, apiJson } from "./client";

export type SignInAction =
  | "SIGNED_IN" | "SIGNED_IN_WITH_PASSKEY" | "SIGN_IN_FAILED"
  | "PASSWORD_CHANGED" | "PASSWORD_RESET" | "PASSKEY_ADDED" | "PASSKEY_REMOVED";

export interface SignInEntry {
  action: SignInAction;
  /** Such as "Chrome on Windows". Null for older entries. */
  device: string | null;
  at: string;
  /** More than one only for wrong passwords, which are added up by day. */
  count: number;
  /** The sign-in that opened this session. */
  current: boolean;
}

export async function listSignIns(): Promise<SignInEntry[]> {
  const entries = await apiJson<SignInEntry[]>("/api/v1/auth/sign-ins");
  if (!Array.isArray(entries)) throw new ApiError(502, "FINWATCH returned an invalid sign-in history.");
  return entries;
}
