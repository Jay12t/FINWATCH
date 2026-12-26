import { useState } from "react";
import type { FinancialAccount } from "../api/accountApi";
import { createSavingsGoal, updateSavingsGoal, type SavingsGoal } from "../api/savingsApi";
import { newIdempotencyKey } from "../api/transactionApi";
import { localDate } from "../utils/dates";
import { formatMoney, validTransactionAmount } from "../utils/money";
import { FormDialog } from "./FormDialog";
import { TextField } from "./TextField";

interface SavingsGoalFormProps {
  /** Accounts that can fund a goal. When editing, only those in the goal's currency are offered. */
  accounts: FinancialAccount[];
  goal?: SavingsGoal;
  onClose: () => void;
  onSaved: (goal: SavingsGoal) => void;
}

export function SavingsGoalForm({ accounts, goal, onClose, onSaved }: SavingsGoalFormProps) {
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [name, setName] = useState(goal?.name ?? "");
  const [targetAmount, setTargetAmount] = useState(goal?.targetAmount ?? "");
  const [targetDate, setTargetDate] = useState(goal?.targetDate ?? "");
  const [description, setDescription] = useState(goal?.description ?? "");
  const [accountId, setAccountId] = useState(goal?.fundingAccountId ?? accounts[0]?.id ?? "");

  const options = goal ? accounts.filter((account) => account.currency === goal.currency) : accounts;
  const currency = goal?.currency ?? options.find((account) => account.id === accountId)?.currency ?? "";
  // The current account may since have been deactivated. Keep it selectable so other edits still work.
  const missingCurrent = goal && !options.some((account) => account.id === goal.fundingAccountId);

  function validate(): string | null {
    if (!name.trim()) return "Enter a goal name.";
    if (!validTransactionAmount(targetAmount.trim())) {
      return "Enter a target above zero, using digits and up to 8 decimal places.";
    }
    if (!targetDate || (targetDate !== goal?.targetDate && targetDate <= localDate())) {
      return "Choose a target date in the future.";
    }
    return accountId ? null : "Choose a funding account.";
  }

  async function save() {
    const input = {
      name: name.trim(),
      description: description.trim() || null,
      targetAmount: targetAmount.trim(),
      targetDate,
      fundingAccountId: accountId,
    };
    onSaved(goal
      ? await updateSavingsGoal(goal.id, input)
      : await createSavingsGoal({ ...input, currency }, idempotencyKey));
  }

  return (
    <FormDialog
      page
      eyebrow={goal ? "GOAL DETAILS" : "NEW GOAL"}
      onClose={onClose}
      onSubmit={save}
      submitLabel={goal ? "Save changes" : "Create goal"}
      title={goal ? "Edit goal" : "Create a savings goal"}
      validate={validate}
    >
      <div className="transaction-form-wide">
        <TextField
          autoComplete="off"
          autoFocus
          id="goal-name"
          label="Goal name"
          maxLength={100}
          onChange={(event) => setName(event.target.value)}
          placeholder="What are you saving for?"
          required
          value={name}
        />
      </div>
      <div className="form-field transaction-form-wide">
        <label className="field-label" htmlFor="goal-account">Funding account</label>
        <select
          className="select-control"
          id="goal-account"
          onChange={(event) => setAccountId(event.target.value)}
          value={accountId}
        >
          {missingCurrent && <option value={goal.fundingAccountId}>{goal.fundingAccountName} (not active)</option>}
          {options.map((account) => (
            <option key={account.id} value={account.id}>
              {account.name} ({formatMoney(account.currentBalance, account.currency)})
            </option>
          ))}
        </select>
        <p className="field-hint">Creating a goal does not move any money.</p>
      </div>
      <TextField
        autoComplete="off"
        id="goal-target"
        inputMode="decimal"
        label={`Target amount${currency ? ` (${currency})` : ""}`}
        onChange={(event) => setTargetAmount(event.target.value)}
        placeholder="0.00"
        required
        value={targetAmount}
      />
      <TextField
        id="goal-date"
        label="Target date"
        min={localDate(1)}
        onChange={(event) => setTargetDate(event.target.value)}
        required
        type="date"
        value={targetDate}
      />
      <div className="transaction-form-wide">
        <TextField
          autoComplete="off"
          id="goal-description"
          label="Description (optional)"
          maxLength={500}
          onChange={(event) => setDescription(event.target.value)}
          value={description}
        />
      </div>
    </FormDialog>
  );
}
