import { useState } from "react";
import { getReport } from "../api/reportApi";
import { downloadCsv } from "../utils/csv";
import { localDate } from "../utils/dates";
import { shiftMonth } from "../utils/periods";
import { comparedName, reportRows } from "../utils/report";
import { datesProblem, periodStart, reportRequest, spanName } from "../utils/reportPeriods";
import { useIsPhone } from "../utils/useIsPhone";
import { useLoaded } from "../utils/useLoaded";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { Loading } from "./Loading";
import { ReportControls, type ReportChoice } from "./ReportControls";
import { ReportContent, reportViews, type ReportView } from "./ReportViews";

function firstChoice(): ReportChoice {
  const today = localDate();
  return {
    period: "MONTH",
    start: periodStart("MONTH", today),
    dates: { from: `${shiftMonth(today.slice(0, 7), -1)}-01`, to: today },
    compare: "PREVIOUS",
    currency: "",
  };
}

export function ReportsPage({ onOpenAccounts }: { onOpenAccounts: () => void }) {
  const [view, setView] = useState<ReportView>("Summary");
  const [choice, setChoice] = useState(firstChoice);
  // Dates that are only half typed must not be asked for.
  const [usableDates, setUsableDates] = useState(choice.dates);
  const isPhone = useIsPhone();
  const request = reportRequest(choice.period, choice.start, usableDates, choice.compare);
  const { data: report, error, retry } = useLoaded(
    JSON.stringify(request), () => getReport(request), "Your report could not be loaded.");

  function change(next: Partial<ReportChoice>) {
    setChoice({ ...choice, ...next });
    if (next.dates && !datesProblem(next.dates)) setUsableDates(next.dates);
  }

  const item = report?.currencies.find(({ currency }) => currency === choice.currency) ?? report?.currencies[0];
  const before = report && comparedName(report);

  const actions = report && item && (
    <div className="report-actions report-controls">
      <Button
        onClick={() => downloadCsv(
          `finwatch-report-${report.from}-to-${report.to}-${item.currency}.csv`, reportRows(report, item))}
        type="button"
        variant="secondary"
      >
        <Icon name="download" size={16} /> Download
      </Button>
      <Button onClick={() => window.print()} type="button" variant="secondary">Print</Button>
    </div>
  );

  return (
    <section className="accounts-page report" aria-label="Reports">
      <ReportControls
        choice={choice}
        currencies={report?.currencies.map(({ currency }) => currency) ?? []}
        currency={item?.currency ?? ""}
        onChange={change}
      />
      <div aria-label="Report" className="phone-chips report-views report-controls" role="group">
        {reportViews.map((name) => (
          <button aria-pressed={view === name} key={name} onClick={() => setView(name)} type="button">{name}</button>
        ))}
      </div>

      {error && (
        <div className="accounts-load-error" role="alert">
          <p>{error}</p>
          <Button onClick={retry} variant="secondary">Try again</Button>
        </div>
      )}
      {!report && !error && <Loading label="Loading your report…" />}
      {report && !item && (
        <EmptyState
          title="Nothing recorded in this period"
          description="Choose other dates, add an account, or include an account in tracking."
          kind="Reports"
        >
          <Button onClick={onOpenAccounts}>Go to accounts</Button>
        </EmptyState>
      )}
      {report && item && (
        <>
          <div className="report-heading">
            <div>
              <h2 className="accounts-heading">
                {spanName(report.from, report.to)}{!report.finished && " so far"}
              </h2>
              <p className="accounts-description">
                <span className="report-printed">{view}, {item.currency}. </span>
                {before && `Compared with ${before}. `}
                Accounts you exclude from tracking are left out.
              </p>
            </div>
            {!isPhone && actions}
          </div>
          <ReportContent {...{ view, report, item, isPhone }} key={`${view}:${item.currency}:${report.from}:${report.to}`} />
          {isPhone && actions}
        </>
      )}
    </section>
  );
}
