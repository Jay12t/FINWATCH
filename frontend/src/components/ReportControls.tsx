import type { Comparison } from "../api/reportApi";
import { localDate } from "../utils/dates";
import {
  datesProblem, isStepped, periodChoices, periodName, recentPeriods, type ChosenDates, type PeriodChoice,
} from "../utils/reportPeriods";
import { Icon } from "./Icon";
import { TextField } from "./TextField";

const comparisons: [Comparison, string][] = [
  ["PREVIOUS", "Period before"],
  ["YEAR_BEFORE", "A year earlier"],
  ["NONE", "Nothing"],
];

export interface ReportChoice {
  period: PeriodChoice;
  /** The first day of a calendar period. */
  start: string;
  dates: ChosenDates;
  compare: Comparison;
  currency: string;
}

export function ReportControls({ choice, currencies, currency, onChange }: {
  choice: ReportChoice;
  currencies: string[];
  currency: string;
  onChange: (change: Partial<ReportChoice>) => void;
}) {
  const { period, start, dates, compare } = choice;
  const problem = period === "CUSTOM" ? datesProblem(dates) : "";

  function choosePeriod(next: PeriodChoice) {
    onChange({ period: next, ...(isStepped(next) && { start: recentPeriods(next)[0] }) });
  }

  return (
    <div className="report-choices report-controls">
      <Select id="report-period" label="Period" onChange={choosePeriod} options={periodChoices} value={period} />
      {isStepped(period) && (
        <PeriodStepper
          name={(first) => periodName(period, first)}
          onChange={(first) => onChange({ start: first })}
          periods={recentPeriods(period)}
          value={start}
        />
      )}
      {period === "CUSTOM" && (
        <>
          {(["from", "to"] as const).map((side) => (
            <TextField
              id={`report-${side}`}
              key={side}
              label={side === "from" ? "First day" : "Last day"}
              max={localDate()}
              onChange={(event) => onChange({ dates: { ...dates, [side]: event.target.value } })}
              type="date"
              value={dates[side]}
            />
          ))}
          {problem && <p className="report-dates-problem" role="alert">{problem}</p>}
        </>
      )}
      <Select
        id="report-compare"
        label="Compare with"
        onChange={(next) => onChange({ compare: next })}
        options={comparisons}
        value={compare}
      />
      {currencies.length > 1 && (
        <Select
          id="report-currency"
          label="Currency"
          onChange={(next) => onChange({ currency: next })}
          options={currencies.map((item): [string, string] => [item, item])}
          value={currency}
        />
      )}
    </div>
  );
}

function Select<T extends string>({ id, label, options, value, onChange }: {
  id: string;
  label: string;
  options: [T, string][];
  value: T;
  onChange: (value: T) => void;
}) {
  return (
    <div className="form-field">
      <label className="field-label" htmlFor={id}>{label}</label>
      <select className="select-control" id={id} onChange={(event) => onChange(event.target.value as T)} value={value}>
        {options.map(([option, name]) => <option key={option} value={option}>{name}</option>)}
      </select>
    </div>
  );
}

/** Steps one period at a time. The name in the middle opens a list to jump further. */
function PeriodStepper({ periods, value, name, onChange }: {
  /** Newest first. */
  periods: string[];
  value: string;
  name: (period: string) => string;
  onChange: (period: string) => void;
}) {
  const index = periods.indexOf(value);
  return (
    <div className="period-stepper">
      <button
        aria-label="Earlier"
        disabled={index >= periods.length - 1}
        onClick={() => onChange(periods[index + 1])}
        type="button"
      >
        <Icon name="chevron-left" size={20} />
      </button>
      <select aria-label="Dates" onChange={(event) => onChange(event.target.value)} value={value}>
        {periods.map((period) => <option key={period} value={period}>{name(period)}</option>)}
      </select>
      <button aria-label="Later" disabled={index <= 0} onClick={() => onChange(periods[index - 1])} type="button">
        <Icon name="chevron-right" size={20} />
      </button>
    </div>
  );
}
