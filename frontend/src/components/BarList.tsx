import { useState } from "react";
import { Button } from "./Button";

const collapsedLength = 6;

export interface BarListItem {
  id: string;
  name: string;
  value: string;
  note: string;
  /** Length of the bar from 0 to 100. */
  length: number;
  negative?: boolean;
  /** Matches the item to its slice in a pie. */
  color?: string;
}

/** Horizontal bars that always show their exact value as text. */
export function BarList({ items, label }: { items: BarListItem[]; label: string }) {
  const [expanded, setExpanded] = useState(false);
  const shown = expanded ? items : items.slice(0, collapsedLength);
  return (
    <>
      <ul className="bar-list" aria-label={label}>
        {shown.map((item) => (
          <li key={item.id}>
            <span className="bar-name">{item.name}</span>
            <strong>{item.value}</strong>
            <span className="bar-track" aria-hidden="true">
              <span className={item.negative ? "bar-negative" : undefined} style={{ width: `${item.length}%`, background: item.color }} />
            </span>
            <span className="bar-note">{item.note}</span>
          </li>
        ))}
      </ul>
      {items.length > collapsedLength && (
        <Button onClick={() => setExpanded(!expanded)} type="button" variant="quiet">
          {expanded ? "Show fewer" : `Show all ${items.length}`}
        </Button>
      )}
    </>
  );
}
