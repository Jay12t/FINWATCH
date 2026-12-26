import type { AccountStatus, AccountType } from "../api/accountApi";

export const accountTypeLabels: Record<AccountType, string> = {
  BANK: "Bank account",
  MOBILE_MONEY: "Mobile money",
  CASH_WALLET: "Cash wallet",
  SAVINGS: "Savings account",
  INVESTMENT: "Investment account",
  CRYPTOCURRENCY: "Cryptocurrency account",
};

export const accountStatusLabels: Record<AccountStatus, string> = {
  ACTIVE: "Active",
  INACTIVE: "Inactive",
  ARCHIVED: "Archived",
};

export const accountIcons: Record<AccountType, "wallet" | "credit-card" | "cash" | "briefcase"> = {
  BANK: "credit-card",
  MOBILE_MONEY: "credit-card",
  CASH_WALLET: "cash",
  SAVINGS: "wallet",
  INVESTMENT: "briefcase",
  CRYPTOCURRENCY: "briefcase",
};
