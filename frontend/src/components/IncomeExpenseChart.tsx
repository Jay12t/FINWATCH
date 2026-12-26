import { useState, type KeyboardEvent } from "react";
import type { CurrencySummary, FlowPoint } from "../api/dashboardApi";
import { formatDate } from "../utils/dates";
import { formatMoney } from "../utils/money";

const maxLabels = 6;

/** The next round number at or above the value: 1, 2, 2.5 or 5 times a power of ten. */
export function axisMaximum(value: number): number {
  if (value <= 0) return 1;
  const power = 10 ** Math.floor(Math.log10(value));
  const step = [1, 2, 2.5, 5, 10].find((candidate) => candidate * power >= value * (1 - 1e-9)) ?? 10;
  return step * power;
}

export const axisNumber = new Intl.NumberFormat("en", { notation: "compact", maximumSignificantDigits: 3 });

export function pointLabel(point: Pick<FlowPoint, "from" | "to">, step: CurrencySummary["step"], short = false): string {
  const start = formatDate(point.from);
  if (step === "MONTH") {
    const [, month, year] = start.split(" ");
    return short ? `${month} ’${year.slice(-2)}` : `${month} ${year}`;
  }
  if (short) return start.split(" ").slice(0, 2).join(" ");
  return point.from === point.to ? start : `${start} to ${formatDate(point.to)}`;
}

/** Bar heights use rounded numbers. Every amount shown as text is the exact figure from the server. */
export function IncomeExpenseChart({ summary }: { summary: CurrencySummary }) {
  const { currency, series, step } = summary;
  const [active, setActive] = useState<number | null>(null);
  const maximum = axisMaximum(Math.max(...series.map((point) =>
    Math.max(Number(point.income), Number(point.expenses)))));
  const labelEvery = Math.ceil(series.length / maxLabels);
  const height = (amount: string) => `${(Number(amount) / maximum) * 100}%`;
  const centre = (index: number) => ((index + .5) / series.length) * 100;
  const shown = active === null ? undefined : series[active];

  function moveWithKeys(event: KeyboardEvent) {
    const last = series.length - 1;
    const next = {
      ArrowLeft: Math.max(0, (active ?? series.length) - 1),
      ArrowRight: Math.min(last, (active ?? -1) + 1),
      Home: 0,
      End: last,
    }[event.key];
    if (next === undefined) return;
    event.preventDefault();
    setActive(next);
  }

  return (
    <>
      <ul className="chart-legend" aria-label="Legend">
        <li><span className="chart-key chart-income" aria-hidden="true" />Income</li>
        <li><span className="chart-key chart-expenses" aria-hidden="true" />Expenses</li>
      </ul>
      <div
        aria-label="Income and expenses over time. Use the arrow keys to read each bar."
        className="flow-chart"
        onBlur={() => setActive(null)}
        onKeyDown={moveWithKeys}
        onMouseLeave={() => setActive(null)}
        role="group"
        tabIndex={0}
      >
        <div className="flow-axis" aria-hidden="true">
          <span>{axisNumber.format(maximum)}</span>
          <span>{axisNumber.format(maximum / 2)}</span>
          <span>0</span>
        </div>
        <div className="flow-plot">
          {series.map((point, index) => (
            <div
              className={`flow-step${active === index ? " flow-step-active" : ""}`}
              key={point.from}
              onClick={() => setActive(index)}
              onMouseEnter={() => setActive(index)}
            >
              <span className="flow-bar chart-income" style={{ height: height(point.income) }} />
              <span className="flow-bar chart-expenses" style={{ height: height(point.expenses) }} />
            </div>
          ))}
          {shown && active !== null && (
            <div
              aria-live="polite"
              className="flow-tooltip"
              role="status"
              style={{ left: `${centre(active)}%`, transform: `translateX(-${centre(active)}%)` }}
            >
              <strong>{pointLabel(shown, step)}</strong>
              <span><i className="chart-key chart-income" />Income <b>{formatMoney(shown.income, currency)}</b></span>
              <span><i className="chart-key chart-expenses" />Expenses <b>{formatMoney(shown.expenses, currency)}</b></span>
            </div>
          )}
        </div>
        <div className="flow-labels" aria-hidden="true">
          {series.map((point, index) => index % labelEvery === 0 && (
            <span key={point.from} style={{ left: `${centre(index)}%` }}>{pointLabel(point, step, true)}</span>
          ))}
        </div>
      </div>
      <details className="chart-table">
        <summary>Show as a table</summary>
        <div>
          <table>
            <thead><tr><th scope="col">Date</th><th scope="col">Income</th><th scope="col">Expenses</th></tr></thead>
            <tbody>
              {series.map((point) => (
                <tr key={point.from}>
                  <th scope="row">{pointLabel(point, step)}</th>
                  <td>{formatMoney(point.income, currency)}</td>
                  <td>{formatMoney(point.expenses, currency)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
    </>
  );
}
