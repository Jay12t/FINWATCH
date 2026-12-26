import { useState, type KeyboardEvent } from "react";
import type { Candle, CurrencySummary } from "../api/dashboardApi";
import { formatMoney, isZeroMoney, subtractMoney } from "../utils/money";
import { Icon } from "./Icon";
import { axisNumber, pointLabel } from "./IncomeExpenseChart";

const maxLabels = 5;

/** Round numbers around the values, so that small movements can still be seen. */
export function axisRange(lowest: number, highest: number): [number, number] {
  const span = highest - lowest || Math.abs(highest) * .1 || 1;
  const power = 10 ** Math.floor(Math.log10(span / 4));
  const step = [1, 2, 2.5, 5, 10].find((candidate) => candidate * power * 4 >= span)! * power;
  const from = Math.floor((lowest - span * .04) / step) * step;
  const to = Math.ceil((highest + span * .04) / step) * step;
  return [lowest >= 0 ? Math.max(0, from) : from, to];
}

/**
 * The total balance over time. A bar runs from where the balance started to where it ended, and the thin
 * line shows the most and least it reached. Positions are rounded; every amount shown as text is exact.
 */
export function BalanceChart({ summary }: { summary: CurrencySummary }) {
  const { candles, currency, step } = summary;
  const [active, setActive] = useState<number | null>(null);
  if (candles.length === 0) {
    return <p className="overview-empty">Your chart starts when you track a {currency} account.</p>;
  }

  const [from, to] = axisRange(
    Math.min(...candles.map((candle) => Number(candle.low))), Math.max(...candles.map((candle) => Number(candle.high))),
  );
  const position = (amount: string | number) => ((Number(amount) - from) / (to - from)) * 100;
  const change = subtractMoney(candles[candles.length - 1].close, candles[0].open);
  const start = Number(candles[0].open);
  const percent = start > 0 ? Math.abs(Number(change) / start * 100) : null;
  const down = change.startsWith("-");
  const labelEvery = Math.ceil(candles.length / maxLabels);
  const centre = (index: number) => ((index + .5) / candles.length) * 100;
  const shown = active === null ? undefined : candles[active];

  function moveWithKeys(event: KeyboardEvent) {
    const last = candles.length - 1;
    const next = {
      ArrowLeft: Math.max(0, (active ?? candles.length) - 1),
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
      <p className="balance-change">
        {isZeroMoney(change) ? "No change" : (
          <>
            <span className={down ? "candle-down" : "candle-up"}><Icon name={down ? "arrow-down" : "arrow-up"} size={15} /></span>
            <strong>{down ? "Down" : "Up"} {formatMoney(change.replace("-", ""), currency)}</strong>
            {percent !== null && ` (${percent.toFixed(1)}%)`}
          </>
        )}
      </p>
      <div
        aria-label="Total balance over time. Use the arrow keys to read each candle."
        className="flow-chart candle-chart"
        onBlur={() => setActive(null)}
        onKeyDown={moveWithKeys}
        onMouseLeave={() => setActive(null)}
        role="group"
        tabIndex={0}
      >
        <div className="flow-axis" aria-hidden="true">
          <span>{axisNumber.format(to)}</span>
          <span>{axisNumber.format((from + to) / 2)}</span>
          <span>{axisNumber.format(from)}</span>
        </div>
        <div className="flow-plot">
          {candles.map((candle, index) => (
            <div
              className={`flow-step candle-step${active === index ? " flow-step-active" : ""}`}
              key={candle.from}
              onClick={() => setActive(index)}
              onMouseEnter={() => setActive(index)}
            >
              <CandleMark candle={candle} position={position} />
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
              {([["Started", shown.open], ["Highest", shown.high], ["Lowest", shown.low], ["Ended", shown.close]])
                .map(([name, amount]) => <span key={name}>{name} <b>{formatMoney(amount, currency)}</b></span>)}
            </div>
          )}
        </div>
        <div className="flow-labels" aria-hidden="true">
          {candles.map((candle, index) => index % labelEvery === 0 && (
            <span key={candle.from} style={{ left: `${centre(index)}%` }}>{pointLabel(candle, step, true)}</span>
          ))}
        </div>
      </div>
      <ul className="chart-legend candle-legend" aria-label="Legend">
        <li><span className="chart-key candle-up" aria-hidden="true" />Balance went up</li>
        <li><span className="chart-key candle-down" aria-hidden="true" />Balance went down</li>
      </ul>
      <details className="chart-table">
        <summary>Show as a table</summary>
        <div>
          <table>
            <thead>
              <tr><th scope="col">Date</th><th scope="col">Started</th><th scope="col">Highest</th><th scope="col">Lowest</th><th scope="col">Ended</th></tr>
            </thead>
            <tbody>
              {candles.map((candle) => (
                <tr key={candle.from}>
                  <th scope="row">{pointLabel(candle, step)}</th>
                  {[candle.open, candle.high, candle.low, candle.close].map((amount, index) => (
                    <td key={index}>{formatMoney(amount, currency)}</td>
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

function CandleMark({ candle, position }: { candle: Candle; position: (amount: string) => number }) {
  const change = subtractMoney(candle.close, candle.open);
  const colour = isZeroMoney(change) ? "candle-flat" : change.startsWith("-") ? "candle-down" : "candle-up";
  const [open, close, high, low] = [candle.open, candle.close, candle.high, candle.low].map(position);
  return (
    <>
      {high > low && <span className={`candle-wick ${colour}`} style={{ bottom: `${low}%`, height: `${high - low}%` }} />}
      <span className={`candle-body ${colour}`} style={{ bottom: `${Math.min(open, close)}%`, height: `${Math.abs(close - open)}%` }} />
    </>
  );
}
