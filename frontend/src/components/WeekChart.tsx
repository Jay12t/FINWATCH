// From Uiverse.io by NK2552003 - https://uiverse.io/NK2552003/silly-moth-73
// MIT License, Copyright (c) NK2552003 (Nitish)

export interface WeekDay {
  date: string;
  value: number;
  /** Read out for the bar, with its exact figure. */
  label: string;
}

function weekday(isoDate: string): string {
  const [year, month, day] = isoDate.split("-").map(Number);
  return new Date(year, month - 1, day).toLocaleDateString("en-GB", { weekday: "short" }).slice(0, 2);
}

/** Seven bars with an average line and a dot on the highest day. Tapping a bar chooses that day. */
export function WeekChart({ days, average, averageLabel, chosenDay, onChoose }: {
  days: WeekDay[];
  average: number;
  averageLabel: string;
  chosenDay: string;
  onChoose: (date: string) => void;
}) {
  const highest = Math.max(...days.map((day) => day.value));
  return (
    <>
      <div className="week-card-chart">
        {highest > 0 && (
          <>
            <span aria-hidden="true" className="week-card-line" style={{ bottom: `${(average / highest) * 100}%` }} />
            <span className="week-card-average">{averageLabel}</span>
          </>
        )}
        {days.map((day) => (
          <button
            aria-label={day.label}
            aria-pressed={day.date === chosenDay}
            className="week-card-day"
            key={day.date}
            onClick={() => onChoose(day.date === chosenDay ? "" : day.date)}
            type="button"
          >
            <span className="week-card-bar" style={{ height: highest > 0 ? `${(day.value / highest) * 100}%` : 0 }}>
              {highest > 0 && day.value === highest && <span className="week-card-dot" />}
            </span>
          </button>
        ))}
      </div>
      <div aria-hidden="true" className="week-card-days">
        {days.map((day) => <span key={day.date}>{weekday(day.date)}</span>)}
      </div>
    </>
  );
}
