import { useState, type KeyboardEvent } from "react";
import type { CurrencySummary } from "../api/dashboardApi";
import { formatDate } from "../utils/dates";
import { formatMoney } from "../utils/money";

const maxLabels = 6;

interface Span {
  from: string;
  to: string;
}

export interface Measure<T> {
  label: string;
  amount: (point: T) => string;
}

/** The next round number at or above the value: 1, 2, 2.5 or 5 times a power of ten. */
export function axisMaximum(value: number): number {
  if (value <= 0) return 1;
  const power = 10 ** Math.floor(Math.log10(value));
  const step = [1, 2, 2.5, 5, 10].find((candidate) => candidate * power >= value * (1 - 1e-9)) ?? 10;
  return step * power;
}

export const axisNumber = new Intl.NumberFormat("en", { notation: "compact", maximumSignificantDigits: 3 });

export function pointLabel(point: Span, step: CurrencySummary["step"], short = false): string {
  const start = formatDate(point.from);
  if (step === "MONTH") {
    const [, month, year] = start.split(" ");
    return short ? `${month} ’${year.slice(-2)}` : `${month} ${year}`;
  }
  if (short) return start.split(" ").slice(0, 2).join(" ");
  return point.from === point.to ? start : `${start} to ${formatDate(point.to)}`;
}

/** Bar heights use rounded numbers. Every amount shown as text is the exact figure from the server. */
export function FlowChart<T extends Span>({ name, currency, series, step, bars, figures = [] }: {
  name: string;
  currency: string;
  series: T[];
  step: CurrencySummary["step"];
  /** One or two, neither ever below zero. */
  bars: Measure<T>[];
  /** Shown as text only, so these can be below zero. */
  figures?: Measure<T>[];
}) {
  const [active, setActive] = useState<number | null>(null);
  const maximum = axisMaximum(Math.max(...series.flatMap((point) => bars.map((bar) => Number(bar.amount(point))))));
  const labelEvery = Math.ceil(series.length / maxLabels);
  const centre = (index: number) => ((index + .5) / series.length) * 100;
  const colour = (index: number) => index === 0 ? "chart-income" : "chart-expenses";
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
      {bars.length > 1 && (
        <ul className="chart-legend" aria-label="Legend">
          {bars.map((bar, index) => (
            <li key={bar.label}><span className={`chart-key ${colour(index)}`} aria-hidden="true" />{bar.label}</li>
          ))}
        </ul>
      )}
      <div
        aria-label={`${name}. Use the arrow keys to read each bar.`}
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
              {bars.map((bar, order) => (
                <span
                  className={`flow-bar ${colour(order)}`}
                  key={bar.label}
                  style={{ height: `${(Number(bar.amount(point)) / maximum) * 100}%` }}
                />
              ))}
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
              {bars.map((bar, index) => (
                <span key={bar.label}>
                  <i className={`chart-key ${colour(index)}`} />{bar.label} <b>{formatMoney(bar.amount(shown), currency)}</b>
                </span>
              ))}
              {figures.map((figure) => (
                <span key={figure.label}>{figure.label} <b>{formatMoney(figure.amount(shown), currency)}</b></span>
              ))}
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
            <thead>
              <tr>
                <th scope="col">Date</th>
                {[...bars, ...figures].map((column) => <th key={column.label} scope="col">{column.label}</th>)}
              </tr>
            </thead>
            <tbody>
              {series.map((point) => (
                <tr key={point.from}>
                  <th scope="row">{pointLabel(point, step)}</th>
                  {[...bars, ...figures].map((column) => (
                    <td key={column.label}>{formatMoney(column.amount(point), currency)}</td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
    </>
  );
}
