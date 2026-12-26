import { useState } from "react";
import { getActivity } from "../api/activityApi";
import { formatDate } from "../utils/dates";
import { useLoaded } from "../utils/useLoaded";
import { WeekChart } from "./WeekChart";

const count = (value: number, one: string, many: string) => `${value.toLocaleString("en-GB")} ${value === 1 ? one : many}`;

/** Real, combined activity on FINWATCH. Without real figures it shows nothing at all. */
export function ActivityCard() {
  const { data } = useLoaded("activity", getActivity, "");
  const [chosenDay, setChosenDay] = useState("");
  if (!data) return null;

  const total = data.records.reduce((sum, day) => sum + day.count, 0);
  const average = total / data.records.length;
  const chosen = data.records.find((day) => day.date === chosenDay);
  const shown = chosen?.count ?? total;

  return (
    <section aria-label="Activity on FINWATCH" className="week-card surface-card">
      <div className="week-card-header"><h2>Happening now</h2></div>
      <p aria-live="polite" className="week-card-total">
        <strong>{shown.toLocaleString("en-GB")}</strong> <span>{shown === 1 ? "record" : "records"}</span>
      </p>
      <p className="week-card-dates">
        Added by everyone {chosen ? `on ${formatDate(chosen.date)}` : "in the last 7 days"}
      </p>
      <WeekChart
        average={average}
        averageLabel={`Avg. ${average.toLocaleString("en-GB", { maximumFractionDigits: 1 })} a day`}
        chosenDay={chosenDay}
        days={data.records.map((day) => ({
          date: day.date, value: day.count, label: `${formatDate(day.date)}: ${count(day.count, "record", "records")}`,
        }))}
        onChoose={setChosenDay}
      />
      <ul aria-label="Totals" className="week-card-latest">
        <li><span>People</span><strong>{data.people.toLocaleString("en-GB")}</strong></li>
        <li><span>Accounts tracked</span><strong>{data.accounts.toLocaleString("en-GB")}</strong></li>
        <li><span>Savings goals</span><strong>{data.savingsGoals.toLocaleString("en-GB")}</strong></li>
      </ul>
    </section>
  );
}
