import { useCallback, useEffect, useState } from "react";
import { listCountries, type Country } from "../api/countryApi";

interface CountrySelectProps {
  id: string;
  value: string;
  disabled?: boolean;
  onChange: (code: string) => void;
}

function currencyLabel(code: string): string {
  try {
    const name = new Intl.DisplayNames(["en"], { type: "currency" }).of(code);
    return name && name !== code ? `${name} (${code})` : code;
  } catch {
    return code;
  }
}

export function CountrySelect({ id, value, disabled = false, onChange }: CountrySelectProps) {
  const [countries, setCountries] = useState<Country[] | null>(null);
  const [failed, setFailed] = useState(false);

  const load = useCallback(() => {
    setFailed(false);
    listCountries().then(setCountries, () => setFailed(true));
  }, []);

  useEffect(load, [load]);

  const selected = countries?.find((country) => country.code === value);

  return (
    <div className="form-field">
      <label className="field-label" htmlFor={id}>Country of residence</label>
      <select
        aria-describedby={`${id}-hint`}
        autoComplete="country"
        className="select-control"
        disabled={disabled || !countries}
        id={id}
        onChange={(event) => onChange(event.target.value)}
        required
        value={countries ? value : ""}
      >
        <option value="">{countries || failed ? "Select your country" : "Loading countries…"}</option>
        {countries?.map((country) => (
          <option key={country.code} value={country.code}>{country.name}</option>
        ))}
      </select>
      {failed ? (
        <p className="field-error" id={`${id}-hint`} role="alert">
          The country list could not be loaded.{" "}
          <button className="onboarding-skip" onClick={load} type="button">Try again</button>
        </p>
      ) : (
        <p className="field-hint" id={`${id}-hint`}>
          {selected
            ? [
                `Dialling code ${selected.diallingCode}`,
                selected.currencyCode && `Usual currency: ${currencyLabel(selected.currencyCode)}`,
              ].filter(Boolean).join(" · ")
            : "Used for your usual currency and the services available where you live."}
        </p>
      )}
    </div>
  );
}
