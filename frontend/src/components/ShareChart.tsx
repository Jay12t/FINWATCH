import { BarList, type BarListItem } from "./BarList";

const colorCount = 5;

export interface Share extends Omit<BarListItem, "length" | "color"> {
  /** Size of the slice. Zero or less has no slice, and is only listed. */
  amount: number;
}

/** A pie of the parts of one whole. The list under it gives every exact value, in the same colors. */
export function ShareChart({ shares, label }: { shares: Share[]; label: string }) {
  const parts = shares.filter((share) => share.amount > 0).sort((first, second) => second.amount - first.amount);
  const total = parts.reduce((sum, share) => sum + share.amount, 0);
  const color = (index: number) => `var(--share-${index < colorCount ? index + 1 : "other"})`;
  const slices = parts.slice(0, colorCount).map((share, index) => ({
    id: share.id, name: share.name, color: color(index), percent: (share.amount / total) * 100,
  }));
  const rest = 100 - slices.reduce((sum, slice) => sum + slice.percent, 0);
  if (parts.length > colorCount) slices.push({ id: "rest", name: "Everything else", color: color(colorCount), percent: rest });
  const gap = slices.length > 1 ? 0.8 : 0;
  let start = 0;

  return (
    <div className="share-chart">
      {slices.length > 0 && (
        <div className="share-pie">
          <svg aria-hidden="true" viewBox="0 0 100 100">
            {slices.map((slice) => {
              const offset = start;
              start += slice.percent;
              return (
                <circle
                  cx="50"
                  cy="50"
                  key={slice.id}
                  pathLength={100}
                  r="39"
                  strokeDasharray={`${Math.max(slice.percent - gap, 0.4)} 100`}
                  strokeDashoffset={-offset}
                  style={{ stroke: slice.color }}
                >
                  <title>{`${slice.name}: ${slice.percent.toFixed(1)}%`}</title>
                </circle>
              );
            })}
          </svg>
          <div>
            <strong>{Math.round(slices[0].percent)}%</strong>
            <span>{slices[0].name}</span>
          </div>
        </div>
      )}
      <BarList
        items={shares.map(({ amount, ...share }) => {
          const place = parts.findIndex((part) => part.id === share.id);
          return {
            ...share,
            color: place < 0 ? undefined : color(place),
            length: total === 0 ? 0 : Math.min(100, (Math.abs(amount) / parts[0].amount) * 100),
          };
        })}
        label={label}
      />
    </div>
  );
}
