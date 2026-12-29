import type { EntryType, Transaction, TransactionCategory } from "../../api/transactionApi";

/** Descriptions, without numbers and punctuation, and the category the person gave each of them. */
export type PastChoices = Map<string, string>;

interface Rule {
  kind: EntryType;
  /** Used when the person has no category like this yet. */
  name: string;
  /** A category of the person's own with one of these words is the same thing. */
  alike: RegExp;
  words: RegExp;
}

/** The first match wins, so "school fees" comes before "fee". Words that could mean anything are left out. */
const rules: Rule[] = [
  { kind: "INCOME", name: "Salary", alike: /\b(salary|wages?|pay)\b/, words: /\b(salary|salaries|payroll|wages?|stipend)\b/ },
  { kind: "INCOME", name: "Interest", alike: /\binterest\b/, words: /\binterest\b/ },
  {
    kind: "EXPENSE", name: "School", alike: /\b(school|education|tuition)\b/,
    words: /\b(school|tuition|university|textbooks?|exam)\b/,
  },
  {
    kind: "EXPENSE", name: "Health", alike: /\b(health|medical|hospital)\b/,
    words: /\b(hospital|clinic|pharmacy|chemist|medical|dental|nhis)\b/,
  },
  {
    kind: "EXPENSE", name: "Airtime and data", alike: /\b(airtime|data|internet|phone)\b/,
    words: /\b(airtime|data bundles?|bundle purchase|internet|broadband)\b/,
  },
  {
    kind: "EXPENSE", name: "Food", alike: /\b(food|groceries|grocery|eating)\b/,
    words: /\b(food|foods|restaurant|eatery|chop bar|kfc|pizza|bakery|groceries|grocery|supermarket|shoprite|breakfast|lunch|dinner|uber eats|bolt food)\b/,
  },
  {
    kind: "EXPENSE", name: "Transport", alike: /\b(transport|transportation|travel|fuel)\b/,
    words: /\b(uber|bolt|yango|trotro|taxi|bus fare|transport|fuel|petrol|filling station|goil)\b/,
  },
  {
    kind: "EXPENSE", name: "Bills", alike: /\b(bills?|utilities)\b/,
    words: /\b(ecg|electricity|ghana water|water bill|dstv|gotv|netflix|spotify|showmax)\b/,
  },
  { kind: "EXPENSE", name: "Rent", alike: /\b(rent|housing)\b/, words: /\b(rent|landlord|hostel)\b/ },
  {
    kind: "EXPENSE", name: "Bank fees", alike: /\b(fees?|charges?)\b/,
    words: /\b(fees?|charges?|commission|e levy|elevy|stamp duty)\b/,
  },
];

const plain = (text: string) => text.toLowerCase().replace(/[^\p{L}]+/gu, " ").trim();

/** Two different answers for the same description are no guide, so it is left out. */
export function learnFrom(transactions: Transaction[]): PastChoices {
  const choices: PastChoices = new Map();
  const mixed = new Set<string>();
  for (const { type, description, categoryId, reversedByTransactionId } of transactions) {
    if ((type !== "INCOME" && type !== "EXPENSE") || !categoryId || reversedByTransactionId) continue;
    const key = `${type} ${plain(description)}`;
    if ((choices.get(key) ?? categoryId) !== categoryId) mixed.add(key);
    choices.set(key, categoryId);
  }
  mixed.forEach((key) => choices.delete(key));
  return choices;
}

const newPrefix = "new:";

/** Stands for a category that is only created if a saved transaction uses it. */
export const newCategoryName = (id: string | null) => id?.startsWith(newPrefix) ? id.slice(newPrefix.length) : null;

/** The ID of a category, a new one to offer, or null when FINWATCH has no good guess. */
export function suggestCategory(
  type: EntryType, description: string, categories: TransactionCategory[], past: PastChoices,
): string | null {
  const text = plain(description);
  if (!text) return null;
  const own = categories.filter((category) => category.kind === type);
  const before = own.find((category) => category.id === past.get(`${type} ${text}`));
  if (before) return before.id;
  const named = own.find((category) => plain(category.name).length > 2 && ` ${text} `.includes(` ${plain(category.name)} `));
  if (named) return named.id;
  const rule = rules.find((candidate) => candidate.kind === type && candidate.words.test(text));
  if (!rule) return null;
  return own.find((category) => rule.alike.test(plain(category.name)))?.id ?? newPrefix + rule.name;
}
