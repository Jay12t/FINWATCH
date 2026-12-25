import { useState } from "react";
import type { Transaction } from "../api/transactionApi";
import { formatDate, localDate } from "../utils/dates";
import { formatMoney } from "../utils/money";
import { Button } from "./Button";
import { Icon } from "./Icon";
import { typeLabels } from "./TransactionRow";

function dayName(date: string): string {
  if (date === localDate()) return "Today";
  return date === localDate(-1) ? "Yesterday" : formatDate(date);
}

/** Records under the day they happened, newest first as the server sends them. Tapping one shows the rest. */
export function PhoneTransactionList({ label, transactions, busy = false, onReverse }: {
  label: string;
  transactions: Transaction[];
  busy?: boolean;
  onReverse?: (transaction: Transaction) => void;
}) {
  const [openKey, setOpenKey] = useState("");
  const days: { date: string; items: Transaction[] }[] = [];
  for (const transaction of transactions) {
    const last = days[days.length - 1];
    if (last?.date === transaction.occurredOn) last.items.push(transaction);
    else days.push({ date: transaction.occurredOn, items: [transaction] });
  }

  return (
    <div aria-label={label} className="phone-days" role="group">
      {days.map((day) => (
        <section aria-label={dayName(day.date)} key={day.date}>
          <h3>{dayName(day.date)}</h3>
          <ul className="surface-card">
            {day.items.map((transaction) => {
              const key = `${transaction.id}:${transaction.accountId}`;
              const incoming = transaction.direction === "IN";
              const reversed = Boolean(transaction.reversedByTransactionId);
              const type = typeLabels[transaction.type] ?? transaction.type;
              return (
                <li key={key}>
                  <button
                    aria-expanded={openKey === key}
                    className="phone-record"
                    onClick={() => setOpenKey(openKey === key ? "" : key)}
                    type="button"
                  >
                    <span aria-hidden="true" className={`transaction-icon${incoming ? " transaction-in" : ""}`}>
                      <Icon name={transaction.type === "TRANSFER" ? "swap" : incoming ? "arrow-down" : "arrow-up"} size={17} />
                    </span>
                    <span className="phone-record-text">
                      <strong>{transaction.description}</strong>
                      <span>{reversed ? "Reversed" : transaction.categoryName ?? type}</span>
                    </span>
                    <span className={`phone-record-amount${incoming ? " transaction-in" : ""}${reversed ? " phone-record-reversed" : ""}`}>
                      {incoming ? "+" : "−"}{formatMoney(transaction.amount, transaction.currency)}
                    </span>
                  </button>
                  {openKey === key && (
                    <div className="phone-record-details">
                      <dl>
                        <div><dt>Account</dt><dd>{transaction.accountName}</dd></div>
                        <div><dt>Type</dt><dd>{type}</dd></div>
                        <div><dt>Date</dt><dd>{formatDate(transaction.occurredOn)}</dd></div>
                      </dl>
                      {onReverse && transaction.reversible && !reversed && (
                        <>
                          <p>Saved transactions are never edited. Reverse one to correct it.</p>
                          <Button
                            aria-label={`Reverse ${transaction.description}`}
                            disabled={busy}
                            onClick={() => onReverse(transaction)}
                            type="button"
                            variant="secondary"
                          >
                            Reverse
                          </Button>
                        </>
                      )}
                    </div>
                  )}
                </li>
              );
            })}
          </ul>
        </section>
      ))}
    </div>
  );
}
