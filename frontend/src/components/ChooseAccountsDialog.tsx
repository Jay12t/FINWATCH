import { useState } from "react";
import type { AccountType, FinancialAccount } from "../api/accountApi";
import type { Connection, LinkedAccount } from "../api/connectionApi";
import { formatMoney } from "../utils/money";
import { FormDialog } from "./FormDialog";

/** The kinds of account an institution can stand behind. */
const joinable: AccountType[] = ["BANK", "SAVINGS", "MOBILE_MONEY"];

interface ChooseAccountsDialogProps {
  connection: Connection;
  /** The person's own accounts. */
  accounts: FinancialAccount[];
  /** FINWATCH accounts that already follow one at an institution. */
  followed: Set<string>;
  onClose: () => void;
  onSave: (accountIds: string[], joinTo: Record<string, string>) => Promise<void>;
}

/** Which of the reported accounts to follow, and whether the person already keeps one of them by hand. */
export function ChooseAccountsDialog({ connection, accounts, followed, onClose, onSave }: ChooseAccountsDialogProps) {
  const candidates = (linked: LinkedAccount) => accounts.filter((account) => account.status === "ACTIVE"
    && account.accountClass === "ASSET" && account.currency === linked.currency
    && joinable.includes(account.type) && !followed.has(account.id));
  // The last 4 digits are the only sign FINWATCH has, so it suggests only a single match.
  const likely = (linked: LinkedAccount) => {
    const same = candidates(linked).filter((account) => linked.accountNumberLast4 !== null
      && account.accountNumberLast4 === linked.accountNumberLast4);
    return same.length === 1 ? same[0].id : "";
  };

  const [chosen, setChosen] = useState(() => connection.accounts.filter((item) => item.chosen).map((item) => item.id));
  const [joins, setJoins] = useState<Record<string, string>>(() => Object.fromEntries(
    connection.accounts.filter((item) => !item.financialAccountId).map((item) => [item.id, likely(item)])));

  const joinTo = Object.fromEntries(Object.entries(joins).filter(([id, target]) => target && chosen.includes(id)));

  return (
    <FormDialog
      eyebrow="STEP 3 OF 3"
      onClose={onClose}
      onSubmit={() => onSave(chosen, joinTo)}
      page
      submitLabel={chosen.length === 0 ? "Follow none" : "Follow these accounts"}
      title={`Which ${connection.institutionName} accounts should FINWATCH follow?`}
      validate={() => new Set(Object.values(joinTo)).size === Object.keys(joinTo).length
        ? null : "Two accounts cannot join the same FINWATCH account."}
    >
      <div className="connect-step transaction-form-wide">
        {connection.accounts.length === 0 && (
          <p className="connect-note">It reported no account that FINWATCH can follow.</p>
        )}
        {connection.accounts.map((linked) => {
          const on = chosen.includes(linked.id);
          const own = accounts.find((account) => account.id === linked.financialAccountId);
          const options = candidates(linked);
          const target = options.find((account) => account.id === joins[linked.id]);
          return (
            <div className="connect-account" key={linked.id}>
              <label className="connect-permission">
                <input
                  checked={on}
                  onChange={(event) => setChosen(event.target.checked
                    ? [...chosen, linked.id] : chosen.filter((id) => id !== linked.id))}
                  type="checkbox"
                />
                <span>
                  <strong>{linked.name}</strong>
                  <span>
                    {[linked.accountNumberLast4 && `•••• ${linked.accountNumberLast4}`, linked.currency]
                      .filter(Boolean).join(" · ")}
                  </span>
                </span>
              </label>
              {on && own && <p className="connect-note">Kept in “{own.name}”.</p>}
              {on && !linked.financialAccountId && options.length > 0 && (
                <div className="form-field">
                  <label className="field-label" htmlFor={`join-${linked.id}`}>
                    Do you already keep {linked.name} in FINWATCH?
                  </label>
                  <select
                    className="select-control"
                    id={`join-${linked.id}`}
                    onChange={(event) => setJoins({ ...joins, [linked.id]: event.target.value })}
                    value={target?.id ?? ""}
                  >
                    <option value="">No, add it as a new account</option>
                    {options.map((account) => (
                      <option key={account.id} value={account.id}>
                        Yes, it is {account.name} ({formatMoney(account.currentBalance, account.currency)})
                      </option>
                    ))}
                  </select>
                  <p className="field-hint">
                    {target
                      ? `${target.id === likely(linked) ? "The last 4 digits are the same. " : ""}Its balance stays as it is. Payments you already typed are matched, not added again.`
                      : "Choose Yes if you added this account yourself, or it is counted twice."}
                  </p>
                </div>
              )}
            </div>
          );
        })}
        <p className="connect-note">Nothing is read from an account you leave out. You can change this later.</p>
      </div>
    </FormDialog>
  );
}
