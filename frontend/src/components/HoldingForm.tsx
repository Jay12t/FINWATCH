import { useState } from "react";
import {
  addHolding, updateHolding, type Holding, type Instrument, type InvestmentKind, type Portfolio,
} from "../api/investmentApi";
import { formatMoney, validOpeningBalance } from "../utils/money";
import { FormDialog } from "./FormDialog";
import { PriceChange } from "./PriceChange";
import { TextField } from "./TextField";

const shownMatches = 8;

export const kindLabels: Record<InvestmentKind, string> = { CRYPTO: "Crypto", GHANA_SHARE: "Ghana shares" };

interface HoldingFormProps {
  holding: Holding | null;
  instruments: Record<InvestmentKind, Instrument[]>;
  defaultCurrency: string;
  onClose: () => void;
  onSaved: (portfolio: Portfolio) => void;
}

export function HoldingForm({ holding, instruments, defaultCurrency, onClose, onSaved }: HoldingFormProps) {
  const [kind, setKind] = useState<InvestmentKind>("CRYPTO");
  const [search, setSearch] = useState("");
  const [chosen, setChosen] = useState<Instrument | null>(null);
  const [quantity, setQuantity] = useState(holding?.quantity ?? "");
  const [amountPaid, setAmountPaid] = useState(holding?.amountPaid ?? "");

  const wanted = search.trim().toLowerCase();
  const matches = instruments[kind]
    .filter((item) => `${item.code} ${item.name}`.toLowerCase().includes(wanted))
    .slice(0, shownMatches);
  const currency = holding?.currency
    ?? (chosen ? (chosen.currencies.includes(defaultCurrency) ? defaultCurrency : chosen.currency) : "");

  return (
    <FormDialog
      eyebrow={holding ? holding.name.toUpperCase() : "NEW INVESTMENT"}
      onClose={onClose}
      onSubmit={async () => {
        const amounts = { quantity: quantity.trim(), amountPaid: amountPaid.trim() || null };
        if (holding) onSaved(await updateHolding(holding.id, amounts));
        else if (chosen) onSaved(await addHolding(chosen, currency, amounts));
      }}
      page={!holding}
      submitLabel={holding ? "Save changes" : "Add investment"}
      title={holding ? "Edit investment" : "Add an investment"}
      validate={() => {
        if (!holding && !chosen) return "Choose an investment from the list.";
        if (!/^\d{1,16}(\.\d{1,12})?$/.test(quantity.trim()) || Number(quantity) <= 0) {
          return "Enter how much you own, such as 0.05 or 100.";
        }
        if (amountPaid.trim() && (!validOpeningBalance(amountPaid.trim()) || amountPaid.trim().startsWith("-"))) {
          return "Enter what you paid as an amount, or leave it empty.";
        }
        return null;
      }}
    >
      {!holding && (
        <>
          <fieldset className="transaction-type">
            <legend className="field-label">Type</legend>
            {(Object.keys(kindLabels) as InvestmentKind[]).map((option) => (
              <label key={option}>
                <input
                  checked={kind === option}
                  name="investment-kind"
                  onChange={() => {
                    setKind(option);
                    setChosen(null);
                    setSearch("");
                  }}
                  type="radio"
                />
                <span>{kindLabels[option]}</span>
              </label>
            ))}
          </fieldset>
          <div className="transaction-form-wide">
            <TextField
              autoComplete="off"
              id="investment-search"
              label="Find it"
              onChange={(event) => {
                setSearch(event.target.value);
                setChosen(null);
              }}
              placeholder={kind === "CRYPTO" ? "Bitcoin or BTC" : "MTNGH"}
              type="search"
              value={search}
            />
          </div>
          <fieldset className="instrument-list transaction-form-wide">
            <legend className="field-label">Choose one</legend>
            {matches.map((item) => (
              <label key={item.symbol}>
                <input
                  checked={chosen?.symbol === item.symbol}
                  name="investment-symbol"
                  onChange={() => setChosen(item)}
                  type="radio"
                />
                <strong>{item.name}{item.name !== item.code && <small> {item.code}</small>}</strong>
                <span>{formatMoney(item.price, item.currency)}</span>
                <PriceChange percent={item.changePercent} />
              </label>
            ))}
            {matches.length === 0 && (
              <p className="field-hint">
                {instruments[kind].length === 0 ? "Live prices cannot be reached right now." : "Nothing found with that name."}
              </p>
            )}
          </fieldset>
        </>
      )}
      <TextField
        autoComplete="off"
        id="investment-quantity"
        inputMode="decimal"
        label="How much you own"
        onChange={(event) => setQuantity(event.target.value)}
        placeholder={kind === "CRYPTO" ? "0.05" : "100"}
        value={quantity}
      />
      <TextField
        autoComplete="off"
        id="investment-paid"
        inputMode="decimal"
        label={`Total paid${currency ? ` in ${currency}` : ""} (optional)`}
        onChange={(event) => setAmountPaid(event.target.value)}
        placeholder="0.00"
        value={amountPaid}
      />
      <p className="field-hint transaction-form-wide">
        Add what you paid to see your profit or loss. FINWATCH only follows prices. It never buys or sells.
      </p>
    </FormDialog>
  );
}
