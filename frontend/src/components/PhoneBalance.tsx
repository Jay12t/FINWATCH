import type { CurrencySummary } from "../api/dashboardApi";
import { formatMoney } from "../utils/money";
import { Icon } from "./Icon";

/** The top of the phone overview: the money first, then what people do most, within reach of a thumb. */
export function PhoneBalance({ summary, note, onAdd, onTransfer, onSave, onReports }: {
  summary: CurrencySummary;
  note: string;
  onAdd: () => void;
  onTransfer: () => void;
  onSave: () => void;
  onReports: () => void;
}) {
  const money = (amount: string) => formatMoney(amount, summary.currency);
  const tracked = summary.accounts.length > 0;
  const actions = [
    { label: "Add", icon: "plus" as const, onClick: onAdd },
    { label: "Transfer", icon: "swap" as const, onClick: onTransfer },
    { label: "Save", icon: "cash" as const, onClick: onSave },
    { label: "Reports", icon: "activity" as const, onClick: onReports },
  ];

  return (
    <>
      <dl className="phone-balance">
        <div className="phone-balance-total">
          <dt>Total balance</dt>
          <dd>{tracked ? money(summary.balance) : "—"}</dd>
          <dd className="phone-balance-note">{tracked ? note : `No ${summary.currency} accounts tracked by then`}</dd>
        </div>
        <div>
          <dt><Icon name="arrow-down" size={14} />Income</dt>
          <dd>{money(summary.income)}</dd>
        </div>
        <div>
          <dt><Icon name="arrow-up" size={14} />Expenses</dt>
          <dd>{money(summary.expenses)}</dd>
        </div>
      </dl>
      <div aria-label="Quick actions" className="phone-actions" role="group">
        {actions.map((action) => (
          <button key={action.label} onClick={action.onClick} type="button">
            <span><Icon name={action.icon} size={21} /></span>
            {action.label}
          </button>
        ))}
      </div>
    </>
  );
}
