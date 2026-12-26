import { monthName } from "../utils/periods";
import { Icon } from "./Icon";

/** Steps one month at a time. Tapping the name opens the phone's own list to jump further. */
export function PhoneMonthPicker({ month, months, onChange }: {
  month: string;
  /** Newest first. */
  months: string[];
  onChange: (month: string) => void;
}) {
  const index = months.indexOf(month);
  return (
    <div className="phone-month">
      <button
        aria-label="Previous month"
        disabled={index >= months.length - 1}
        onClick={() => onChange(months[index + 1])}
        type="button"
      >
        <Icon name="chevron-left" size={20} />
      </button>
      <select aria-label="Month" onChange={(event) => onChange(event.target.value)} value={month}>
        {months.map((option) => <option key={option} value={option}>{monthName(option)}</option>)}
      </select>
      <button aria-label="Next month" disabled={index <= 0} onClick={() => onChange(months[index - 1])} type="button">
        <Icon name="chevron-right" size={20} />
      </button>
    </div>
  );
}
