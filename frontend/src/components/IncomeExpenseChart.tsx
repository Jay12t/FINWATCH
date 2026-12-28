import type { CurrencySummary, FlowPoint } from "../api/dashboardApi";
import { FlowChart, type Measure } from "./FlowChart";

export const incomeAndExpenses: Measure<FlowPoint>[] = [
  { label: "Income", amount: (point) => point.income },
  { label: "Expenses", amount: (point) => point.expenses },
];

export function IncomeExpenseChart({ summary }: { summary: CurrencySummary }) {
  return (
    <FlowChart
      bars={incomeAndExpenses}
      currency={summary.currency}
      name="Income and expenses over time"
      series={summary.series}
      step={summary.step}
    />
  );
}
