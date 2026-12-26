import { useCallback, useEffect, useRef, useState } from "react";
import {
  getPortfolio, listInstruments, removeHolding,
  type Holding, type Instrument, type InvestmentKind, type Portfolio, type PortfolioTotal,
} from "../api/investmentApi";
import { formatMoney } from "../utils/money";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { HoldingForm, kindLabels } from "./HoldingForm";
import { Icon } from "./Icon";
import { Loading } from "./Loading";
import { PriceChange } from "./PriceChange";
import { ShareChart } from "./ShareChart";

const refreshEvery = 60_000;
/** A move this large in a day is pointed out. */
const shockPercent = 5;
const marketCount = 5;

interface Loaded {
  portfolio: Portfolio;
  instruments: Record<InvestmentKind, Instrument[]>;
}

function signed(amount: string, currency: string): string {
  return Number(amount) > 0 ? `+${formatMoney(amount, currency)}` : formatMoney(amount, currency);
}

function timeOf(moment: string): string {
  return new Date(moment).toLocaleString("en-GB", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
}

/** Coins keep their order, largest first. Shares that moved most come first. */
function marketToday(kind: InvestmentKind, items: Instrument[]): Instrument[] {
  return (kind === "CRYPTO" ? items : [...items].sort((first, second) =>
    Math.abs(Number(second.changePercent ?? 0)) - Math.abs(Number(first.changePercent ?? 0)))).slice(0, marketCount);
}

export function InvestmentsPage({ defaultCurrency }: { defaultCurrency: string }) {
  const [data, setData] = useState<Loaded | null>(null);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [adding, setAdding] = useState(false);
  const [editing, setEditing] = useState<Holding | null>(null);
  const [removing, setRemoving] = useState("");
  /** A refresh that started before a change must not bring the old holdings back. */
  const changes = useRef(0);

  const load = useCallback(async () => {
    const started = ++changes.current;
    try {
      const [portfolio, coins, shares] = await Promise.all([
        getPortfolio(), listInstruments("CRYPTO"), listInstruments("GHANA_SHARE"),
      ]);
      if (started !== changes.current) return;
      setData({ portfolio, instruments: { CRYPTO: coins, GHANA_SHARE: shares } });
      setError("");
    } catch (failure) {
      if (started === changes.current) {
        setError(failure instanceof Error ? failure.message : "Your investments could not be loaded.");
      }
    }
  }, []);

  useEffect(() => {
    void load();
    const refresh = () => {
      if (!document.hidden) void load();
    };
    const timer = window.setInterval(refresh, refreshEvery);
    document.addEventListener("visibilitychange", refresh);
    return () => {
      changes.current++;
      window.clearInterval(timer);
      document.removeEventListener("visibilitychange", refresh);
    };
  }, [load]);

  function show(portfolio: Portfolio, message: string) {
    changes.current++;
    setData((current) => current && { ...current, portfolio });
    setNotice(message);
    setAdding(false);
    setEditing(null);
  }

  async function remove(holding: Holding) {
    if (!window.confirm(`Stop tracking ${holding.name}? This removes your record of it, not the investment itself.`)) return;
    setRemoving(holding.id);
    setError("");
    try {
      show(await removeHolding(holding.id), `${holding.name} removed.`);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "This investment could not be removed.");
    } finally {
      setRemoving("");
    }
  }

  if (!data) {
    return error ? (
      <div className="accounts-load-error" role="alert">
        <p>{error}</p>
        <Button onClick={() => void load()} variant="secondary">Try again</Button>
      </div>
    ) : <Loading label="Loading your investments…" />;
  }

  const { portfolio: { holdings, totals }, instruments } = data;
  const shocks = holdings.filter((holding) => Math.abs(Number(holding.changePercent ?? 0)) >= shockPercent);

  return (
    <section aria-label="Investments" className="accounts-page investments-page">
      {error && <p className="accounts-message accounts-error" role="alert">{error} The prices below may be old.</p>}
      {notice && <p className="accounts-message accounts-success" role="status">{notice}</p>}

      {holdings.length === 0 ? (
        <EmptyState
          title="Track your first investment"
          description="Add the crypto or Ghana Stock Exchange shares you own. FINWATCH keeps their prices up to date."
          kind="Investments"
        >
          <Button onClick={() => setAdding(true)}><Icon name="plus" size={17} /> Add an investment</Button>
        </EmptyState>
      ) : (
        <>
          {totals.map((total) => <TotalCard key={total.currency} total={total} />)}
          <Button className="investment-add" onClick={() => setAdding(true)}>
            <Icon name="plus" size={17} /> Add investment
          </Button>
          {shocks.length > 0 && (
            <ul aria-label="Big moves today" className="shock-list">
              {shocks.map((holding) => (
                <li key={holding.id}>
                  <Icon name="activity" size={18} />
                  <span>
                    <strong>{holding.name} moved a lot in the last day</strong>
                    {holding.dayChange && <> Yours changed by {signed(holding.dayChange, holding.currency)}.</>}
                  </span>
                  <PriceChange percent={holding.changePercent} />
                </li>
              ))}
            </ul>
          )}
          <section aria-label="What you own" className="overview-panel surface-card">
            <div className="overview-panel-heading"><h2>What you own</h2></div>
            <ul className="holding-list">
              {holdings.map((holding) => (
                <li key={holding.id}>
                  <div className="holding-line">
                    <strong>{holding.name}</strong>
                    <strong>{holding.value === null ? "No price now" : formatMoney(holding.value, holding.currency)}</strong>
                  </div>
                  <div className="holding-line">
                    <span>{holding.quantity} {holding.code}{holding.price && ` at ${formatMoney(rounded(holding.price), holding.currency)}`}</span>
                    {holding.price !== null && <PriceChange percent={holding.changePercent} />}
                  </div>
                  <div className="holding-line">
                    <span>
                      {holding.gain === null
                        ? holding.amountPaid === null ? "Add what you paid to see profit or loss" : ""
                        : `${Number(holding.gain) < 0 ? "Loss" : "Profit"} ${signed(holding.gain, holding.currency)}${
                          holding.gainPercent === null ? "" : ` (${holding.gainPercent}%)`}`}
                    </span>
                    <span className="holding-actions">
                      <Button aria-label={`Edit ${holding.name}`} onClick={() => setEditing(holding)} type="button" variant="quiet">Edit</Button>
                      <Button
                        aria-label={`Remove ${holding.name}`}
                        disabled={removing === holding.id}
                        onClick={() => void remove(holding)}
                        type="button"
                        variant="quiet"
                      >
                        Remove
                      </Button>
                    </span>
                  </div>
                  {holding.asOf && <p className="field-hint">Price from {timeOf(holding.asOf)}</p>}
                </li>
              ))}
            </ul>
          </section>
          {totals.map(({ currency, value }) => {
            const priced = holdings.filter((holding) => holding.currency === currency && Number(holding.value) > 0)
              .sort((first, second) => Number(second.value) - Number(first.value));
            return priced.length > 1 && (
              <section aria-label={`Your ${currency} investments`} className="overview-panel surface-card" key={currency}>
                <div className="overview-panel-heading"><h2>How they are spread</h2></div>
                <ShareChart
                  label={`Your ${currency} investments`}
                  shares={priced.map((holding) => ({
                    id: holding.id,
                    name: holding.name,
                    value: formatMoney(holding.value ?? "0", currency),
                    note: `${((Number(holding.value) / Number(value)) * 100).toFixed(1)}% of your ${currency} investments`,
                    amount: Number(holding.value),
                  }))}
                />
              </section>
            );
          })}
        </>
      )}

      <div className="overview-columns">
        {(Object.keys(kindLabels) as InvestmentKind[]).map((kind) => (
          <section aria-label={`${kindLabels[kind]} today`} className="overview-panel surface-card" key={kind}>
            <div className="overview-panel-heading"><h2>{kindLabels[kind]} today</h2></div>
            {instruments[kind].length === 0 ? (
              <p className="overview-empty">Live prices cannot be reached right now.</p>
            ) : (
              <ul className="holding-list">
                {marketToday(kind, instruments[kind]).map((item) => (
                  <li className="holding-line" key={item.symbol}>
                    <strong>{item.name}</strong>
                    <span>{formatMoney(rounded(item.price), item.currency)}</span>
                    <PriceChange percent={item.changePercent} />
                  </li>
                ))}
              </ul>
            )}
          </section>
        ))}
      </div>
      <p className="field-hint">
        Prices refresh every minute while this page is open, and can be a few minutes behind. Crypto{" "}
        <a href="https://www.coingecko.com" rel="noopener noreferrer" target="_blank">data provided by CoinGecko</a>. Shares
        from <a href="https://dev.kwayisi.org/apis/gse" rel="noopener noreferrer" target="_blank">GSE-API</a>, at their last
        traded price. For information only, not advice.
      </p>

      {(adding || editing) && (
        <HoldingForm
          defaultCurrency={defaultCurrency}
          holding={editing}
          instruments={instruments}
          onClose={() => {
            setAdding(false);
            setEditing(null);
          }}
          onSaved={(portfolio) => show(portfolio, editing ? "Investment updated." : "Investment added.")}
        />
      )}
    </section>
  );
}

/** Large prices need 2 decimal places. Very small ones keep 4 meaningful digits. */
function rounded(price: string): string {
  const value = Number(price);
  return value >= 1 ? value.toFixed(2) : value.toFixed(Math.min(12, 3 - Math.floor(Math.log10(value))));
}

function TotalCard({ total }: { total: PortfolioTotal }) {
  return (
    <dl className="phone-balance investment-total">
      <div className="phone-balance-total">
        <dt>Investments worth now</dt>
        <dd>{formatMoney(total.value, total.currency)}</dd>
        {total.withoutPrice > 0 && <dd className="phone-balance-note">{total.withoutPrice} without a price not counted</dd>}
      </div>
      <div>
        <dt>Last 24 hours</dt>
        <dd>{signed(total.dayChange, total.currency)}</dd>
      </div>
      {total.gain !== null && (
        <div>
          <dt>{Number(total.gain) < 0 ? "Loss" : "Profit"} so far</dt>
          <dd>{signed(total.gain, total.currency)}</dd>
        </div>
      )}
    </dl>
  );
}
