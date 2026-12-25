import { ApiError, apiJson } from "./client";

export interface Country {
  code: string;
  alpha3Code: string;
  name: string;
  diallingCode: string;
  currencyCode: string | null;
}

export type Availability = "AVAILABLE" | "UNAVAILABLE";

export interface CountryServices {
  country: Country;
  identityVerification: Availability;
  accountConnections: Availability;
}

export async function listCountries(): Promise<Country[]> {
  const countries = await apiJson<unknown>("/api/v1/countries");
  if (!Array.isArray(countries)) throw new ApiError(502, "FINWATCH returned an invalid country list.");
  return countries as Country[];
}

export function getCountryServices(code: string): Promise<CountryServices> {
  return apiJson(`/api/v1/countries/${encodeURIComponent(code)}`);
}
