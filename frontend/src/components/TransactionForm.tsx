import { useEffect, useState, type FormEvent } from "react";
import type { FinancialAccount } from "../api/accountApi";
import {
  createCategory,
  newIdempotencyKey,
  recordTransaction,
  removeCategory,
  type EntryType,
  type Transaction,
  type TransactionCategory,
} from "../api/transactionApi";
import { localDate } from "../utils/dates";
import { formatMoney, validTransactionAmount } from "../utils/money";
import { Button } from "./Button";
import { Icon } from "./Icon";
import { TextField } from "./TextField";

interface TransactionFormProps {
  accounts: FinancialAccount[];
  categories: TransactionCategory[];
  initialAccountId: string;
  onCategoriesChange: (categories: TransactionCategory[]) => void;
  onClose: () => void;
  onSaved: (transaction: Transaction) => void;
}

function messageFrom(error: unknown): string {
  return error instanceof Error ? error.message : "FINWATCH could not save this transaction. Try again.";
}

export function TransactionForm({
  accounts,
  categories,
  initialAccountId,
  onCategoriesChange,
  onClose,
  onSaved,
}: TransactionFormProps) {
  // One key for this form: pressing Save again after a failure can never record it twice.
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [type, setType] = useState<EntryType>("EXPENSE");
  const [accountId, setAccountId] = useState(
    accounts.some((account) => account.id === initialAccountId) ? initialAccountId : accounts[0]?.id ?? "",
  );
  const [amount, setAmount] = useState("");
  const [description, setDescription] = useState("");
  const [occurredOn, setOccurredOn] = useState(localDate);
  const [categoryId, setCategoryId] = useState("");
  const [newCategory, setNewCategory] = useState<string | null>(null);
  const [formError, setFormError] = useState("");
  const [busy, setBusy] = useState(false);

  const account = accounts.find((candidate) => candidate.id === accountId);
  const matchingCategories = categories.filter((category) => category.kind === type);
  const selectedCategory = matchingCategories.find((category) => category.id === categoryId);

  useEffect(() => {
    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === "Escape" && !busy) onClose();
    }
    window.addEventListener("keydown", closeOnEscape);
    return () => window.removeEventListener("keydown", closeOnEscape);
  }, [busy, onClose]);

  async function run(action: () => Promise<void>) {
    setBusy(true);
    setFormError("");
    try {
      await action();
    } catch (error) {
      setFormError(messageFrom(error));
    } finally {
      setBusy(false);
    }
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    if (!account) {
      setFormError("Choose an account.");
    } else if (!validTransactionAmount(amount.trim())) {
      setFormError("Enter an amount above zero, using digits and up to 8 decimal places.");
    } else if (!description.trim()) {
      setFormError("Enter a description.");
    } else if (!occurredOn || occurredOn > localDate()) {
      setFormError("Choose a date that is not in the future.");
    } else if (newCategory?.trim()) {
      setFormError("Add or cancel the new category first.");
    } else {
      void run(async () => onSaved(await recordTransaction({
        type,
        accountId: account.id,
        amount: amount.trim(),
        currency: account.currency,
        categoryId: selectedCategory?.id ?? null,
        description: description.trim(),
        occurredOn,
      }, idempotencyKey)));
    }
  }

  function addCategory() {
    const name = newCategory?.trim();
    if (!name) {
      setFormError("Enter a category name.");
      return;
    }
    void run(async () => {
      const created = await createCategory(type, name);
      onCategoriesChange([...categories, created].sort((a, b) => a.name.localeCompare(b.name)));
      setCategoryId(created.id);
      setNewCategory(null);
    });
  }

  function deleteCategory(category: TransactionCategory) {
    if (!window.confirm(`Remove the category “${category.name}”? Past transactions keep it.`)) return;
    void run(async () => {
      await removeCategory(category.id);
      onCategoriesChange(categories.filter((candidate) => candidate.id !== category.id));
      setCategoryId("");
    });
  }

  return (
    <div className="account-form-backdrop" onMouseDown={(event) => {
      if (event.target === event.currentTarget && !busy) onClose();
    }}>
      <section
        aria-labelledby="transaction-form-title"
        aria-modal="true"
        className="account-form-dialog surface-card"
        role="dialog"
      >
        <div className="account-form-heading">
          <div>
            <p className="page-eyebrow">NEW TRANSACTION</p>
            <h2 id="transaction-form-title">Add a transaction</h2>
          </div>
          <Button aria-label="Close transaction form" disabled={busy} onClick={onClose} type="button" variant="quiet">
            <Icon name="x" size={20} />
          </Button>
        </div>
        <form className="transaction-form" onSubmit={submit} noValidate>
          <fieldset className="transaction-type">
            <legend className="field-label">Type</legend>
            {(["EXPENSE", "INCOME"] as const).map((option) => (
              <label key={option}>
                <input
                  checked={type === option}
                  name="transaction-type"
                  onChange={() => {
                    setType(option);
                    setCategoryId("");
                    setNewCategory(null);
                  }}
                  type="radio"
                />
                <span>{option === "EXPENSE" ? "Expense" : "Income"}</span>
              </label>
            ))}
          </fieldset>
          <div className="form-field transaction-form-wide">
            <label className="field-label" htmlFor="transaction-account">Account</label>
            <select
              className="select-control"
              id="transaction-account"
              onChange={(event) => setAccountId(event.target.value)}
              value={accountId}
            >
              {accounts.map((option) => (
                <option key={option.id} value={option.id}>
                  {option.name} ({formatMoney(option.currentBalance, option.currency)})
                </option>
              ))}
            </select>
          </div>
          <TextField
            autoComplete="off"
            autoFocus
            id="transaction-amount"
            inputMode="decimal"
            label={`Amount${account ? ` (${account.currency})` : ""}`}
            onChange={(event) => setAmount(event.target.value)}
            placeholder="0.00"
            required
            value={amount}
          />
          <TextField
            id="transaction-date"
            label="Date"
            max={localDate()}
            onChange={(event) => setOccurredOn(event.target.value)}
            required
            type="date"
            value={occurredOn}
          />
          <div className="transaction-form-wide">
            <TextField
              autoComplete="off"
              id="transaction-description"
              label="Description"
              maxLength={500}
              onChange={(event) => setDescription(event.target.value)}
              required
              value={description}
            />
          </div>
          {newCategory === null ? (
            <div className="form-field transaction-form-wide">
              <label className="field-label" htmlFor="transaction-category">Category (optional)</label>
              <select
                className="select-control"
                id="transaction-category"
                onChange={(event) => setCategoryId(event.target.value)}
                value={selectedCategory?.id ?? ""}
              >
                <option value="">No category</option>
                {matchingCategories.map((category) => (
                  <option key={category.id} value={category.id}>{category.name}</option>
                ))}
              </select>
              <div className="transaction-category-actions">
                <Button disabled={busy} onClick={() => setNewCategory("")} type="button" variant="quiet">
                  New category
                </Button>
                {selectedCategory && (
                  <Button disabled={busy} onClick={() => deleteCategory(selectedCategory)} type="button" variant="quiet">
                    Remove category
                  </Button>
                )}
              </div>
            </div>
          ) : (
            <div className="transaction-form-wide">
              <TextField
                autoComplete="off"
                autoFocus
                id="transaction-new-category"
                label={`New ${type === "INCOME" ? "income" : "expense"} category`}
                maxLength={100}
                onChange={(event) => setNewCategory(event.target.value)}
                onKeyDown={(event) => {
                  if (event.key !== "Enter") return;
                  event.preventDefault();
                  if (!busy) addCategory();
                }}
                value={newCategory}
              />
              <div className="transaction-category-actions">
                <Button disabled={busy} onClick={addCategory} type="button" variant="secondary">Add category</Button>
                <Button disabled={busy} onClick={() => setNewCategory(null)} type="button" variant="quiet">
                  Cancel category
                </Button>
              </div>
            </div>
          )}
          {formError && <p className="form-error-message transaction-form-wide" role="alert">{formError}</p>}
          <div className="account-form-actions">
            <Button disabled={busy} onClick={onClose} type="button" variant="secondary">Cancel</Button>
            <Button disabled={busy} type="submit">{busy ? "Saving…" : "Save transaction"}</Button>
          </div>
        </form>
      </section>
    </div>
  );
}
