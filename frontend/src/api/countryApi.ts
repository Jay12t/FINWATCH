import { ApiError, apiJson } from "./client";

export interface Country {
  code: string;
  alpha3Code: string;
  name: string;
  diallingCode: string;
  currencyCode: string | null;
}

export type Availability = "AVAILABLE" | "UNAVAILABLE";

/** A name to choose for an account added by hand. FINWATCH is not connected to it. */
export interface Institution {
  kind: "BANK" | "MOBILE_MONEY";
  name: string;
}

export interface CountryServices {
  country: Country;
  identityVerification: Availability;
  accountConnections: Availability;
  institutions: Institution[];
}

export async function listCountries(): Promise<Country[]> {
  const countries = await apiJson<unknown>("/api/v1/countries");
  if (!Array.isArray(countries)) throw new ApiError(502, "FINWATCH returned an invalid country list.");
  return countries as Country[];
}

export function getCountryServices(code: string): Promise<CountryServices> {
  return apiJson(`/api/v1/countries/${encodeURIComponent(code)}`);
}
