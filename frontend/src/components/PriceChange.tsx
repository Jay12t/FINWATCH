/** Today's move. The arrow and sign say the direction, so it never depends on color. */
export function PriceChange({ percent }: { percent: string | null }) {
  if (percent === null) return <span className="price-change">No change given</span>;
  const value = Number(percent);
  const direction = value > 0 ? "up" : value < 0 ? "down" : "same";
  return (
    <span className={`price-change price-${direction}`}>
      <span aria-hidden="true">{value > 0 ? "▲ " : value < 0 ? "▼ " : ""}</span>
      {value > 0 ? "+" : value < 0 ? "−" : ""}{Math.abs(value).toFixed(2)}%
    </span>
  );
}
