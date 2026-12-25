import { useState } from "react";
import { listAccounts } from "../api/accountApi";
import { getDashboard, type Dashboard } from "../api/dashboardApi";
import { findInsights, hasUsual, insightRanges, usualMonths } from "../utils/insights";
import { useIsPhone } from "../utils/useIsPhone";
import { useLoaded } from "../utils/useLoaded";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { Loading } from "./Loading";
import { PhoneInsights } from "./PhoneInsights";

interface InsightsPageProps {
  onOpenAccounts: () => void;
  onOpenTransactions: () => void;
}

async function loadInsights() {
  const ranges = insightRanges();
  const [accounts, thisMonth, samePoint, usual, year] = await Promise.all([
    listAccounts(),
    getDashboard(ranges.thisMonth),
    getDashboard(ranges.samePoint),
    getDashboard(ranges.usual),
    getDashboard(ranges.year),
  ]);
  return { ranges, accounts, thisMonth, samePoint, usual, year };
}

export function InsightsPage({ onOpenAccounts, onOpenTransactions }: InsightsPageProps) {
  const isPhone = useIsPhone();
  const [currency, setCurrency] = useState("");
  const { data, error, retry } = useLoaded("insights", loadInsights, "Your insights could not be loaded.");

  if (error) {
    return (
      <div className="accounts-load-error" role="alert">
        <p>{error}</p>
        <Button onClick={retry} variant="secondary">Try again</Button>
      </div>
    );
  }
  if (!data) return <Loading label="Loading your insights…" />;

  const currencies = data.thisMonth.currencies;
  const summary = currencies.find((item) => item.currency === currency) ?? currencies[0];
  if (!summary) {
    const excluded = data.thisMonth.excludedAccounts > 0;
    return (
      <EmptyState
        title={excluded ? "No tracked accounts" : "Start with your first account"}
        description={excluded
          ? "All your accounts are excluded from tracking. Include one to see its insights here."
          : "Add an account and record your income and expenses. Patterns in them will then appear here."}
        kind="Insights"
      >
        <Button onClick={onOpenAccounts}>{excluded ? "Go to accounts" : "Add an account"}</Button>
      </EmptyState>
    );
  }

  const inCurrency = (dashboard: Dashboard) =>
    dashboard.currencies.find((item) => item.currency === summary.currency);
  const figures = {
    thisMonth: summary,
    samePoint: inCurrency(data.samePoint),
    usual: inCurrency(data.usual),
    year: inCurrency(data.year),
  };
  const insights = findInsights(figures, data.ranges, data.accounts);

  return (
    <section aria-label="Insights" className="accounts-page">
      {currencies.length > 1 && (isPhone ? (
        <div aria-label="Currency" className="phone-chips" role="group">
          {currencies.map((item) => (
            <button
              aria-pressed={item.currency === summary.currency}
              key={item.currency}
              onClick={() => setCurrency(item.currency)}
              type="button"
            >
              {item.currency}
            </button>
          ))}
        </div>
      ) : (
        <div className="overview-filters">
          <div className="form-field">
            <label className="field-label" htmlFor="insights-currency">Currency</label>
            <select
              className="select-control"
              id="insights-currency"
              onChange={(event) => setCurrency(event.target.value)}
              value={summary.currency}
            >
              {currencies.map((item) => <option key={item.currency}>{item.currency}</option>)}
            </select>
          </div>
        </div>
      ))}
      {insights.length === 0 ? (
        <EmptyState
          title="Nothing to show yet"
          description={`Record some ${summary.currency} income and expenses, and patterns in them will appear here.`}
          kind="Insights"
        >
          <Button onClick={onOpenTransactions}>Go to transactions</Button>
        </EmptyState>
      ) : isPhone ? <PhoneInsights insights={insights} key={summary.currency} /> : (
        <ul aria-label="What your records show" className="insight-list">
          {insights.map((insight) => (
            <li className="surface-card" key={insight.id}>
              <span aria-hidden="true" className="account-type-icon"><Icon name={insight.icon} size={19} /></span>
              <div>
                <h2>{insight.title}</h2>
                <p>{insight.detail}</p>
              </div>
            </li>
          ))}
        </ul>
      )}
      <p className="accounts-description">
        {!hasUsual(figures)
          && `After ${usualMonths} full months of records, you will also see how each category compares with your usual. `}
        Insights describe your own records. They are not predictions or financial advice.
      </p>
    </section>
  );
}
