import { useId } from "react";
import { chartData, type DateRange } from "../data/demoData";

interface BalanceChartProps {
  range: DateRange;
}

function points(values: number[]) {
  const left = 4;
  const right = 696;
  const top = 14;
  const bottom = 216;
  return values.map((value, index) => {
    const x = left + (right - left) * index / (values.length - 1);
    const y = bottom - (bottom - top) * value / 100;
    return `${x},${y}`;
  }).join(" ");
}

export function BalanceChart({ range }: BalanceChartProps) {
  const data = chartData[range];
  const gradientId = useId().replaceAll(":", "");
  const income = points(data.income);
  const expenses = points(data.expenses);
  const incomeStart = income.split(" ")[0].split(",")[0];
  const incomeEnd = income.split(" ").at(-1)?.split(",")[0];

  return (
    <div className="chart-wrap">
      <svg
        className="balance-chart"
        viewBox="0 0 720 270"
        role="img"
        aria-label={`Sample income and expenses chart for the last ${range.toLowerCase()}`}
        preserveAspectRatio="none"
      >
        <defs>
          <linearGradient id={gradientId} x1="0" x2="0" y1="0" y2="1">
            <stop offset="0%" stopColor="var(--accent)" stopOpacity=".2" />
            <stop offset="100%" stopColor="var(--accent)" stopOpacity="0" />
          </linearGradient>
        </defs>
        {[14, 64, 115, 165, 216].map((y, index) => (
          <g key={y}>
            <line x1="4" x2="696" y1={y} y2={y} className="chart-grid" />
            <text x="714" y={y + 4} className="chart-y-label" textAnchor="end">
              {4 - index}k
            </text>
          </g>
        ))}
        <polygon
          points={`${incomeStart},216 ${income} ${incomeEnd},216`}
          fill={`url(#${gradientId})`}
          className="chart-area"
        />
        <polyline points={expenses} fill="none" className="chart-line chart-line-expense" />
        <polyline points={income} fill="none" className="chart-line chart-line-income" />
        {data.labels.map((label, index) => {
          const x = 4 + 692 * index / (data.labels.length - 1);
          const y = 216 - 202 * data.income[index] / 100;
          return (
            <g key={label}>
              <circle cx={x} cy={y} r="5" className="chart-point-halo" />
              <circle cx={x} cy={y} r="3" className="chart-point" />
              <text x={x} y="251" className="chart-x-label" textAnchor="middle">
                {label}
              </text>
            </g>
          );
        })}
      </svg>
    </div>
  );
}
