import { ApiError, apiJson } from "./client";

export type InvestmentKind = "CRYPTO" | "GHANA_SHARE";

/** Amounts are decimal strings. Everything from `price` on is null while there is no price. */
export interface Holding {
  id: string;
  kind: InvestmentKind;
  symbol: string;
  code: string;
  name: string;
  quantity: string;
  amountPaid: string | null;
  currency: string;
  price: string | null;
  changePercent: string | null;
  value: string | null;
  dayChange: string | null;
  gain: string | null;
  gainPercent: string | null;
  asOf: string | null;
}

export interface PortfolioTotal {
  currency: string;
  value: string;
  dayChange: string;
  gain: string | null;
  withoutPrice: number;
}

export interface Portfolio {
  holdings: Holding[];
  totals: PortfolioTotal[];
}

export interface Instrument {
  kind: InvestmentKind;
  symbol: string;
  code: string;
  name: string;
  price: string;
  currency: string;
  currencies: string[];
  changePercent: string | null;
  asOf: string;
}

export interface HoldingAmounts {
  quantity: string;
  amountPaid: string | null;
}

const base = "/api/v1/investments";

async function portfolio(path = "", init?: RequestInit): Promise<Portfolio> {
  const result = await apiJson<Portfolio>(`${base}${path}`, init);
  if (!Array.isArray(result?.holdings) || !Array.isArray(result.totals)) {
    throw new ApiError(502, "FINWATCH returned invalid investments.");
  }
  return result;
}

export const getPortfolio = () => portfolio();

export async function listInstruments(kind: InvestmentKind): Promise<Instrument[]> {
  const instruments = await apiJson<Instrument[]>(`${base}/instruments?kind=${kind}`);
  if (!Array.isArray(instruments)) throw new ApiError(502, "FINWATCH returned invalid prices.");
  return instruments;
}

export function addHolding(instrument: Instrument, currency: string, amounts: HoldingAmounts): Promise<Portfolio> {
  return portfolio("", {
    method: "POST",
    body: JSON.stringify({ kind: instrument.kind, symbol: instrument.symbol, currency, ...amounts }),
  });
}

export function updateHolding(id: string, amounts: HoldingAmounts): Promise<Portfolio> {
  return portfolio(`/${encodeURIComponent(id)}`, { method: "PUT", body: JSON.stringify(amounts) });
}

export function removeHolding(id: string): Promise<Portfolio> {
  return portfolio(`/${encodeURIComponent(id)}`, { method: "DELETE" });
}
