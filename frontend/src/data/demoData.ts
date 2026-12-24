export type TransactionKind = "income" | "expense";

export interface Transaction {
  id: string;
  name: string;
  detail: string;
  category: string;
  date: string;
  amount: number;
  kind: TransactionKind;
  initials: string;
  tone: string;
}

export type DateRange = "7 days" | "30 days" | "90 days";

export const demoTransactions: Transaction[] = [
  {
    id: "tx-1",
    name: "Kofi Mensah",
    detail: "Mobile money · **** 2841",
    category: "Transfer",
    date: "Today, 10:42 AM",
    amount: 1250,
    kind: "income",
    initials: "KM",
    tone: "mint",
  },
  {
    id: "tx-2",
    name: "Shoprite Accra Mall",
    detail: "Visa debit · **** 0912",
    category: "Groceries",
    date: "Today, 9:18 AM",
    amount: 486.5,
    kind: "expense",
    initials: "S",
    tone: "orange",
  },
  {
    id: "tx-3",
    name: "Monthly salary",
    detail: "Employer payment",
    category: "Income",
    date: "Yesterday",
    amount: 12500,
    kind: "income",
    initials: "↗",
    tone: "blue",
  },
  {
    id: "tx-4",
    name: "Bolt ride",
    detail: "Visa debit · **** 0912",
    category: "Transport",
    date: "Yesterday",
    amount: 78,
    kind: "expense",
    initials: "B",
    tone: "purple",
  },
  {
    id: "tx-5",
    name: "Melcom",
    detail: "Mobile money · **** 2841",
    category: "Shopping",
    date: "Dec 20, 2025",
    amount: 920,
    kind: "expense",
    initials: "M",
    tone: "pink",
  },
];

export const chartData: Record<DateRange, {
  labels: string[];
  income: number[];
  expenses: number[];
}> = {
  "7 days": {
    labels: ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"],
    income: [28, 48, 36, 68, 51, 82, 72],
    expenses: [22, 32, 29, 42, 34, 48, 37],
  },
  "30 days": {
    labels: ["1 Dec", "5 Dec", "10 Dec", "15 Dec", "20 Dec", "25 Dec", "30 Dec"],
    income: [34, 57, 43, 82, 61, 91, 73],
    expenses: [24, 39, 31, 48, 37, 57, 44],
  },
  "90 days": {
    labels: ["Oct 1", "Oct 15", "Nov 1", "Nov 15", "Dec 1", "Dec 15", "Dec 30"],
    income: [39, 51, 46, 68, 58, 84, 76],
    expenses: [30, 35, 29, 43, 38, 51, 42],
  },
};

export const activityLevels = [
  0, 1, 0, 2, 1, 3, 0, 2, 1, 0, 3, 2, 1, 0,
  1, 2, 3, 1, 0, 2, 2, 1, 0, 3, 2, 1, 3, 2,
  0, 1, 2, 3, 1, 0, 2, 3, 2, 1, 0, 2, 1, 3,
  2, 1, 0, 3, 2, 1, 2, 3, 1, 0, 2, 1, 3, 2,
];
