import type { Transaction, TransactionType } from "../api/transactionApi";
import { formatDate } from "../utils/dates";
import { formatMoney } from "../utils/money";
import { Button } from "./Button";
import { Icon } from "./Icon";

export const typeLabels: Partial<Record<TransactionType, string>> = {
  INCOME: "Income",
  EXPENSE: "Expense",
  TRANSFER: "Transfer",
  REVERSAL: "Reversal",
  OPENING_BALANCE: "Opening balance",
  BALANCE_ADJUSTMENT: "Balance correction",
};

/** Shows the reverse action only when `onReverse` is given. */
export function TransactionRow({ transaction, busy = false, onReverse }: {
  transaction: Transaction;
  busy?: boolean;
  onReverse?: () => void;
}) {
  const incoming = transaction.direction === "IN";
  return (
    <li className={`transaction-row${onReverse ? "" : " transaction-row-plain"}`}>
      <span className={`transaction-icon${incoming ? " transaction-in" : ""}`} aria-hidden="true">
        <Icon name={incoming ? "arrow-down" : "arrow-up"} size={17} />
      </span>
      <div className="transaction-summary">
        <h3>{transaction.description}</h3>
        <p>
          {[
            formatDate(transaction.occurredOn),
            transaction.accountName,
            typeLabels[transaction.type] ?? transaction.type,
            transaction.categoryName,
          ].filter(Boolean).join(" · ")}
        </p>
      </div>
      <p className={`transaction-amount${incoming ? " transaction-in" : ""}`}>
        {incoming ? "+" : "−"}{formatMoney(transaction.amount, transaction.currency)}
      </p>
      <div className="transaction-action">
        {transaction.reversedByTransactionId ? (
          <span className="account-status">Reversed</span>
        ) : onReverse && transaction.reversible && (
          <Button
            aria-label={`Reverse ${transaction.description}`}
            disabled={busy}
            onClick={onReverse}
            type="button"
            variant="quiet"
          >
            Reverse
          </Button>
        )}
      </div>
    </li>
  );
}
