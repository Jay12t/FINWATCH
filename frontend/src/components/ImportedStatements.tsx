import { useState } from "react";
import { deleteImportedStatement, type ImportedStatement } from "../api/statementApi";
import { formatDate } from "../utils/dates";
import { formatMoney, isZeroMoney, subtractMoney } from "../utils/money";
import { FormDialog } from "./FormDialog";

const transactions = (count: number) => `${count} transaction${count === 1 ? "" : "s"}`;

interface ImportedStatementsProps {
  /** Newest first. */
  statements: ImportedStatement[];
  onClose: () => void;
  onDeleted: (statement: ImportedStatement, result: { removed: number; balance: string }) => void;
}

/** Shows what each imported statement added, and takes one back whole. */
export function ImportedStatements({ statements, onClose, onDeleted }: ImportedStatementsProps) {
  const [chosenId, setChosenId] = useState(statements.length === 1 ? statements[0].id : "");
  const chosen = statements.find((statement) => statement.id === chosenId);
  const money = (amount: string) => formatMoney(amount, chosen?.currency ?? "");

  return (
    <FormDialog
      destructive
      eyebrow="STATEMENT IMPORT"
      onClose={onClose}
      onSubmit={async () => onDeleted(chosen!, await deleteImportedStatement(chosen!.id))}
      page
      submitLabel="Delete statement"
      title="Delete an imported statement"
      validate={() => chosen ? null : "Choose the statement to delete."}
    >
      <fieldset className="statement-balance transaction-form-wide">
        <legend className="field-label">Which statement?</legend>
        {statements.map((statement) => (
          <label key={statement.id}>
            <input
              checked={statement.id === chosenId}
              name="imported-statement"
              onChange={() => setChosenId(statement.id)}
              type="radio"
            />
            <span>
              <strong>{statement.accountName}, {transactions(statement.count)}</strong>
              {statement.from === statement.to
                ? formatDate(statement.from) : `${formatDate(statement.from)} to ${formatDate(statement.to)}`}
              <span>Imported on {formatDate(statement.importedOn)}{statement.accountRemoved && ", account removed"}</span>
            </span>
          </label>
        ))}
      </fieldset>
      {chosen && (
        <p className="statement-summary transaction-form-wide" role="status">
          <span>
            {isZeroMoney(subtractMoney(chosen.balance, chosen.balanceAfterRemoval))
              ? `Your ${chosen.accountName} balance stays ${money(chosen.balance)}.`
              : `Your ${chosen.accountName} balance goes from ${money(chosen.balance)} to ${money(chosen.balanceAfterRemoval)}.`}
          </span>
          <span>
            {chosen.count === 1 ? "Its transaction leaves" : `All ${chosen.count} transactions leave`} your history and
            reports. You can import the same file again later.
          </span>
        </p>
      )}
    </FormDialog>
  );
}
