import { useState } from "react";
import type { FinancialAccount } from "../api/accountApi";
import { moveSavings, type SavingsGoal } from "../api/savingsApi";
import { newIdempotencyKey } from "../api/transactionApi";
import { localDate } from "../utils/dates";
import { formatMoney, validTransactionAmount } from "../utils/money";
import { useIsPhone } from "../utils/useIsPhone";
import { FormDialog } from "./FormDialog";
import { TextField } from "./TextField";

interface SavingsMoneyFormProps {
  /** Active accounts in the goal's currency. */
  accounts: FinancialAccount[];
  direction: "contributions" | "withdrawals";
  goal: SavingsGoal;
  onClose: () => void;
  onSaved: (goal: SavingsGoal) => void;
}

export function SavingsMoneyForm({ accounts, direction, goal, onClose, onSaved }: SavingsMoneyFormProps) {
  // One key for this form: pressing the button again after a failure can never move money twice.
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [accountId, setAccountId] = useState(
    accounts.some((account) => account.id === goal.fundingAccountId)
      ? goal.fundingAccountId
      : accounts[0]?.id ?? "",
  );
  const [amount, setAmount] = useState("");
  const [occurredOn, setOccurredOn] = useState(localDate);
  const isPhone = useIsPhone();
  const adding = direction === "contributions";

  function validate(): string | null {
    if (!accountId) return "Choose an account.";
    if (!validTransactionAmount(amount.trim())) {
      return "Enter an amount above zero, using digits and up to 8 decimal places.";
    }
    return !occurredOn || occurredOn > localDate() ? "Choose a date that is not in the future." : null;
  }

  const amountField = (
    <TextField
      autoComplete="off"
      autoFocus
      id="savings-amount"
      inputMode="decimal"
      label={`Amount (${goal.currency})`}
      onChange={(event) => setAmount(event.target.value)}
      placeholder="0.00"
      required
      value={amount}
    />
  );

  return (
    <FormDialog
      eyebrow={goal.name.toUpperCase()}
      onClose={onClose}
      onSubmit={async () => onSaved(await moveSavings(
        goal.id,
        direction,
        { accountId, amount: amount.trim(), currency: goal.currency, occurredOn },
        idempotencyKey,
      ))}
      submitLabel={adding ? "Add money" : "Withdraw"}
      title={adding ? "Add money to this goal" : "Withdraw from this goal"}
      validate={validate}
    >
      {isPhone && <div className="transfer-amount-field transaction-form-wide">{amountField}</div>}
      <div className="form-field transaction-form-wide">
        <label className="field-label" htmlFor="savings-account">{adding ? "From account" : "To account"}</label>
        <select
          className="select-control"
          id="savings-account"
          onChange={(event) => setAccountId(event.target.value)}
          value={accountId}
        >
          {accounts.map((account) => (
            <option key={account.id} value={account.id}>
              {account.name} ({formatMoney(account.currentBalance, account.currency)})
            </option>
          ))}
        </select>
      </div>
      {!isPhone && amountField}
      <TextField
        id="savings-date"
        label="Date"
        max={localDate()}
        onChange={(event) => setOccurredOn(event.target.value)}
        required
        type="date"
        value={occurredOn}
      />
      <p className="field-hint transaction-form-wide">
        {adding
          ? "This moves money out of the account and into your goal. It is a transfer, not an expense."
          : `This goal holds ${formatMoney(goal.savedAmount, goal.currency)}. The money goes back to the account you choose.`}
      </p>
    </FormDialog>
  );
}
