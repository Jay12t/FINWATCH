import { useState } from "react";
import type { FinancialAccount } from "../api/accountApi";
import { newIdempotencyKey } from "../api/transactionApi";
import { createTransfer, type Transfer } from "../api/transferApi";
import { formatDate, localDate } from "../utils/dates";
import { addMoney, formatMoney, validTransactionAmount } from "../utils/money";
import { useIsPhone } from "../utils/useIsPhone";
import { FactList } from "./FactList";
import { FormDialog } from "./FormDialog";
import { Icon } from "./Icon";
import { TextField } from "./TextField";

interface TransferFormProps {
  /** Active accounts that hold money. At least two share a currency. */
  accounts: FinancialAccount[];
  onClose: () => void;
  onSaved: (transfer: Transfer) => void;
}

/** Accounts this one can send to: same currency, and not itself. */
export function destinationsFor(source: FinancialAccount | undefined, accounts: FinancialAccount[]) {
  return accounts.filter((account) => account.id !== source?.id && account.currency === source?.currency);
}

export function TransferForm({ accounts, onClose, onSaved }: TransferFormProps) {
  const isPhone = useIsPhone();
  // One key for this form: confirming again after a failure can never move the money twice.
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [reviewing, setReviewing] = useState(false);
  const [sourceId, setSourceId] = useState(
    () => accounts.find((account) => destinationsFor(account, accounts).length > 0)?.id ?? "",
  );
  const [chosenDestinationId, setChosenDestinationId] = useState("");
  const [amount, setAmount] = useState("");
  const [description, setDescription] = useState("");
  const [reference, setReference] = useState("");
  const [occurredOn, setOccurredOn] = useState(localDate);

  const source = accounts.find((account) => account.id === sourceId);
  const destinations = destinationsFor(source, accounts);
  const destination = destinations.find((account) => account.id === chosenDestinationId) ?? destinations[0];
  const currency = source?.currency ?? "";
  const validAmount = validTransactionAmount(amount.trim());
  const sourceAfter = source && validAmount ? addMoney(source.currentBalance, `-${amount.trim()}`) : null;
  const destinationAfter = destination && validAmount ? addMoney(destination.currentBalance, amount.trim()) : null;

  function validate(): string | null {
    if (!source) return "Choose the account to send from.";
    if (!destination) return `You have no other active ${currency} account to send to.`;
    if (!validAmount) return "Enter an amount above zero, using digits and up to 8 decimal places.";
    if (sourceAfter?.startsWith("-")) {
      return `${source.name} has only ${formatMoney(source.currentBalance, currency)}.`;
    }
    return !occurredOn || occurredOn > localDate() ? "Choose a date that is not in the future." : null;
  }

  if (reviewing && source && destination && sourceAfter && destinationAfter) {
    return (
      <FormDialog
        page
        eyebrow="STEP 2 OF 2"
        key="review"
        onBack={() => setReviewing(false)}
        onClose={onClose}
        onSubmit={async () => onSaved(await createTransfer({
          sourceAccountId: source.id,
          destinationAccountId: destination.id,
          amount: amount.trim(),
          currency,
          description: description.trim(),
          reference: reference.trim(),
          occurredOn,
        }, idempotencyKey))}
        submitLabel="Confirm transfer"
        title="Check your transfer"
        validate={() => null}
      >
        <p className="transfer-amount transaction-form-wide">{formatMoney(amount.trim(), currency)}</p>
        <div className="transaction-form-wide">
          <FactList
            facts={[
              ["From", source.name],
              ["To", destination.name],
              ["Date", formatDate(occurredOn)],
              ["Description", description.trim() || "None"],
              ["Reference", reference.trim() || "None"],
              [`${source.name} after`, formatMoney(sourceAfter, currency)],
              [`${destination.name} after`, formatMoney(destinationAfter, currency)],
            ]}
          />
        </div>
        <p className="field-hint transaction-form-wide">
          This updates your records here. It does not move money at your bank. Saved transfers cannot be
          edited; to undo one, transfer the money back.
        </p>
      </FormDialog>
    );
  }

  function swapAccounts() {
    setSourceId(destination?.id ?? sourceId);
    setChosenDestinationId(sourceId);
  }

  const sourcePicker = (
    <AccountPicker
      accounts={accounts}
      after={sourceAfter}
      id="transfer-source"
      label="From account"
      onChange={setSourceId}
      selected={source}
    />
  );
  const destinationPicker = (
    <AccountPicker
      accounts={destinations}
      after={destinationAfter}
      id="transfer-destination"
      label="To account"
      onChange={setChosenDestinationId}
      selected={destination}
    />
  );
  const amountField = (
    <TextField
      autoComplete="off"
      id="transfer-amount"
      inputMode="decimal"
      label={`Amount (${currency})`}
      onChange={(event) => setAmount(event.target.value)}
      placeholder="0.00"
      required
      value={amount}
    />
  );

  return (
    <FormDialog
      page
      eyebrow="STEP 1 OF 2"
      key="details"
      onClose={onClose}
      onSubmit={async () => setReviewing(true)}
      submitLabel="Review"
      title="New transfer"
      validate={validate}
    >
      {isPhone ? (
        <>
          <div className="transfer-amount-field transaction-form-wide">{amountField}</div>
          <div className="transfer-route transaction-form-wide">
            {sourcePicker}
            <button aria-label="Swap accounts" disabled={!destination} onClick={swapAccounts} type="button">
              <Icon name="swap" size={19} />
            </button>
            {destinationPicker}
          </div>
        </>
      ) : (
        <>
          {sourcePicker}
          {destinationPicker}
          {amountField}
        </>
      )}
      <TextField
        id="transfer-date"
        label="Date"
        max={localDate()}
        onChange={(event) => setOccurredOn(event.target.value)}
        required
        type="date"
        value={occurredOn}
      />
      <TextField
        autoComplete="off"
        id="transfer-description"
        label="Description (optional)"
        maxLength={500}
        onChange={(event) => setDescription(event.target.value)}
        value={description}
      />
      <TextField
        autoComplete="off"
        id="transfer-reference"
        label="Reference (optional)"
        maxLength={160}
        onChange={(event) => setReference(event.target.value)}
        value={reference}
      />
    </FormDialog>
  );
}

function AccountPicker({ id, label, accounts, selected, after, onChange }: {
  id: string;
  label: string;
  accounts: FinancialAccount[];
  selected: FinancialAccount | undefined;
  after: string | null;
  onChange: (id: string) => void;
}) {
  return (
    <div className="form-field">
      <label className="field-label" htmlFor={id}>{label}</label>
      <select
        aria-describedby={`${id}-balance`}
        className="select-control"
        disabled={accounts.length === 0}
        id={id}
        onChange={(event) => onChange(event.target.value)}
        value={selected?.id ?? ""}
      >
        {accounts.length === 0 && <option value="">No matching account</option>}
        {accounts.map((account) => (
          <option key={account.id} value={account.id}>{account.name} ({account.currency})</option>
        ))}
      </select>
      <p className="field-hint" id={`${id}-balance`}>
        {selected
          ? <>Balance {formatMoney(selected.currentBalance, selected.currency)}
            {after !== null && <><br />After {formatMoney(after, selected.currency)}</>}</>
          : "Both accounts must be active and use the same currency."}
      </p>
    </div>
  );
}
