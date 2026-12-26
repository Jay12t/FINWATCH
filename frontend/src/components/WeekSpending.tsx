import { useState } from "react";
import { getDashboard } from "../api/dashboardApi";
import { listTransactions } from "../api/transactionApi";
import { formatDate, localDate } from "../utils/dates";
import { divideMoney, formatMoney, isZeroMoney } from "../utils/money";
import { useLoaded } from "../utils/useLoaded";
import { Button } from "./Button";
import { Loading } from "./Loading";
import { WeekChart } from "./WeekChart";

const days = 7;
const latestCount = 2;

async function loadWeek() {
  const from = localDate(1 - days);
  const [dashboard, expenses] = await Promise.all([
    getDashboard({ from }),
    listTransactions({ accountId: "", type: "EXPENSE", page: 0, size: 25, from, trackedOnly: true }),
  ]);
  return { dashboard, expenses: expenses.items };
}

/** What was spent on each of the last seven days, from the same figures as the rest of the overview. */
export function WeekSpending({ currency, onOpenReports }: { currency: string; onOpenReports: () => void }) {
  const { data, error, retry } = useLoaded("week", loadWeek, "This week’s spending could not be loaded.");
  const [chosenDay, setChosenDay] = useState("");

  const summary = data?.dashboard.currencies.find((item) => item.currency === currency);
  const spentOn = new Map(summary?.series.map((point) => [point.from, point.expenses]));
  const bars = Array.from({ length: days }, (_, index) => {
    const date = localDate(index + 1 - days);
    return { date, amount: spentOn.get(date) ?? "0" };
  });
  const total = summary?.expenses ?? "0";
  const average = divideMoney(total, days);
  const chosen = bars.find((bar) => bar.date === chosenDay);
  // The amount leads and the currency follows in a lighter weight, as in the original design.
  const shownAmount = formatMoney(chosen?.amount ?? total, currency).slice(currency.length + 1);
  const latest = data?.expenses.filter((item) =>
    item.currency === currency && !item.reversedByTransactionId).slice(0, latestCount) ?? [];

  return (
    <section aria-label="This week’s spending" className="week-card surface-card">
      <div className="week-card-header">
        <h2>This week</h2>
        <button className="week-card-more" onClick={onOpenReports} type="button">Full stats <span aria-hidden="true">→</span></button>
      </div>
      {error ? (
        <div role="alert">
          <p className="overview-empty">{error}</p>
          <Button onClick={retry} variant="secondary">Try again</Button>
        </div>
      ) : !data ? <Loading label="Loading your week…" /> : (
        <>
          <p aria-live="polite" className="week-card-total">
            <strong>{shownAmount}</strong> <span>{currency}</span>
          </p>
          <p className="week-card-dates">
            {chosen ? `Spent on ${formatDate(chosen.date)}` : `Spent ${formatDate(bars[0].date)} to ${formatDate(bars[days - 1].date)}`}
          </p>
          <WeekChart
            average={Number(average)}
            averageLabel={`Avg. ${formatMoney(average, currency)}`}
            chosenDay={chosenDay}
            days={bars.map((bar) => ({
              date: bar.date, value: Number(bar.amount), label: `${formatDate(bar.date)}: ${formatMoney(bar.amount, currency)}`,
            }))}
            onChoose={setChosenDay}
          />
          {isZeroMoney(total) ? (
            <p className="week-card-none">Nothing spent in the last 7 days.</p>
          ) : (
            <ul aria-label="Latest expenses" className="week-card-latest">
              {latest.map((item) => (
                <li key={`${item.id}:${item.accountId}`}>
                  <span>{item.description}</span>
                  <strong>{formatMoney(item.amount, item.currency)}</strong>
                </li>
              ))}
            </ul>
          )}
        </>
      )}
    </section>
  );
}
