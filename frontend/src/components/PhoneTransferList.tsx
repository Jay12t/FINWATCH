import type { Transfer } from "../api/transferApi";
import { dayName, groupByDay } from "../utils/days";
import { formatMoney } from "../utils/money";
import { Icon } from "./Icon";

/** Transfers under the day they happened. Tapping one opens its details. */
export function PhoneTransferList({ transfers, onOpen }: { transfers: Transfer[]; onOpen: (id: string) => void }) {
  return (
    <div aria-label="Transfers" className="phone-days" role="group">
      {groupByDay(transfers).map((day) => (
        <section aria-label={dayName(day.date)} key={day.date}>
          <h3>{dayName(day.date)}</h3>
          <ul className="surface-card">
            {day.items.map((transfer) => (
              <li key={transfer.id}>
                <button className="phone-record" onClick={() => onOpen(transfer.id)} type="button">
                  <span aria-hidden="true" className="transaction-icon"><Icon name="swap" size={17} /></span>
                  <span className="phone-record-text">
                    <strong>{transfer.sourceAccountName}</strong>
                    <span>to {transfer.destinationAccountName}</span>
                  </span>
                  <span className="phone-record-amount">{formatMoney(transfer.amount, transfer.currency)}</span>
                </button>
              </li>
            ))}
          </ul>
        </section>
      ))}
    </div>
  );
}
