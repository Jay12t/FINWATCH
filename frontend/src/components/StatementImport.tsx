import { useState } from "react";
import type { FinancialAccount } from "../api/accountApi";
import {
  checkStatement,
  importStatement,
  maxStatementLines,
  type ImportResult,
  type LineStatus,
} from "../api/statementApi";
import type { TransactionCategory } from "../api/transactionApi";
import { formatDate, localDate } from "../utils/dates";
import { addMoney, formatMoney, isZeroMoney, subtractMoney } from "../utils/money";
import { openStatement, type StatementTable } from "../utils/statement";
import { readLines, usable, type Columns, type DateOrder, type ReadStatement, type Role, type StatementLine } from "../utils/statement/lines";
import { Button } from "./Button";
import { FormDialog } from "./FormDialog";
import { Icon } from "./Icon";

const shownAtOnce = 50;

const askedRoles: [Role, string][] = [
  ["date", "Date"],
  ["description", "Description"],
  ["amount", "Amount, in one column"],
  ["in", "Money in"],
  ["out", "Money out"],
  ["balance", "Balance after"],
];

interface ReviewLine extends StatementLine {
  chosen: boolean;
  categoryId: string | null;
  status: LineStatus;
}

interface StatementImportProps {
  accounts: FinancialAccount[];
  categories: TransactionCategory[];
  initialAccountId: string;
  onClose: () => void;
  onImported: (result: ImportResult, account: FinancialAccount) => void;
}

export function StatementImport({ accounts, categories, initialAccountId, onClose, onImported }: StatementImportProps) {
  const [accountId, setAccountId] = useState(
    accounts.some((account) => account.id === initialAccountId) ? initialAccountId : accounts[0]?.id ?? "",
  );
  const [step, setStep] = useState<"file" | "columns" | "review">("file");
  const [file, setFile] = useState<File | null>(null);
  const [table, setTable] = useState<StatementTable | null>(null);
  const [columns, setColumns] = useState<Columns>({});
  const [read, setRead] = useState<ReadStatement | null>(null);
  const [lines, setLines] = useState<ReviewLine[]>([]);
  const [shown, setShown] = useState(shownAtOnce);
  const [keepBalance, setKeepBalance] = useState(false);
  const [checking, setChecking] = useState(false);
  const [dateError, setDateError] = useState("");

  const account = accounts.find((candidate) => candidate.id === accountId);
  const chosen = lines.filter((line) => line.chosen);

  /** Balance changes are the other way round for money owed. */
  function balanceWith(items: StatementLine[]): string {
    const owed = account?.accountClass === "LIABILITY";
    return items.reduce(
      (balance, line) => ((line.type === "INCOME") !== owed ? addMoney : subtractMoney)(balance, line.amount),
      String(account?.currentBalance ?? "0"),
    );
  }

  async function review(opened: StatementTable, using: Columns, order?: DateOrder) {
    const result = readLines(opened.rows, using, order);
    if (result.lines.length === 0) {
      throw new Error("No transactions were found in this file. Check that it is a statement with dates and amounts.");
    }
    if (result.lines.length > maxStatementLines) {
      throw new Error(`This statement has ${result.lines.length} transactions. Choose a shorter period, with up to ${maxStatementLines}.`);
    }
    const statuses = await checkStatement(accountId, result.lines);
    const found = result.lines.map((line, index): ReviewLine => ({
      ...line,
      categoryId: null,
      status: statuses[index],
      chosen: statuses[index] === "NEW" && line.occurredOn <= localDate(),
    }));
    setRead(result);
    setLines(found);
    setShown(shownAtOnce);
    setKeepBalance(balanceAlreadyRight(found.filter((line) => line.chosen), result.closingBalance));
    setStep("review");
  }

  /** A balance typed in when the account was added usually includes everything before that day. */
  function balanceAlreadyRight(items: StatementLine[], closing: string | null): boolean {
    if (!account || items.length === 0) return false;
    const now = String(account.currentBalance);
    if (closing !== null && isZeroMoney(subtractMoney(closing, now))) return true;
    if (closing !== null && isZeroMoney(subtractMoney(closing, balanceWith(items)))) return false;
    return !isZeroMoney(now) && items.some((line) => line.occurredOn < account.createdAt.slice(0, 10));
  }

  async function changeDateOrder(order: DateOrder) {
    if (!table) return;
    setChecking(true);
    setDateError("");
    try {
      await review(table, columns, order);
    } catch (error) {
      setDateError(error instanceof Error ? error.message : "The dates could not be changed. Try again.");
    } finally {
      setChecking(false);
    }
  }

  function change(source: string, changes: Partial<ReviewLine>) {
    setLines((current) => current.map((line) => line.source === source ? { ...line, ...changes } : line));
  }

  function validate(): string | null {
    if (step === "file") return !account ? "Choose an account." : !file ? "Choose your statement file." : null;
    if (step === "columns") {
      return usable(columns) ? null : "Choose the date column, and the amount or the money in and out columns.";
    }
    if (chosen.length === 0) return "Tick at least one transaction to save.";
    if (chosen.some((line) => !line.description.trim())) return "Every ticked transaction needs a description.";
    if (chosen.some((line) => line.occurredOn > localDate())) return "Untick transactions with a date in the future.";
    return null;
  }

  async function submit() {
    if (step === "file") {
      const opened = await openStatement(file!);
      setTable(opened);
      setColumns(opened.columns ?? {});
      if (opened.columns) await review(opened, opened.columns);
      else setStep("columns");
    } else if (step === "columns") {
      await review(table!, columns);
    } else {
      onImported(await importStatement({
        accountId, currency: account!.currency, keepBalance, lines: chosen,
      }), account!);
    }
  }

  const count = `${chosen.length} transaction${chosen.length === 1 ? "" : "s"}`;
  const money = (amount: string) => formatMoney(amount, account?.currency ?? "");

  return (
    <FormDialog
      eyebrow="STATEMENT IMPORT"
      key={step}
      onBack={step === "file" ? undefined : () => setStep("file")}
      onClose={onClose}
      onSubmit={submit}
      page
      submitLabel={step === "review" ? `Save ${count}` : "Read statement"}
      title={step === "file" ? "Import a statement" : step === "columns" ? "Which column is which?" : "Check before saving"}
      validate={validate}
    >
      {step === "file" && (
        <>
          <div className="form-field transaction-form-wide">
            <label className="field-label" htmlFor="statement-account">Account the statement is for</label>
            <select
              className="select-control"
              id="statement-account"
              onChange={(event) => setAccountId(event.target.value)}
              value={accountId}
            >
              {accounts.map((option) => (
                <option key={option.id} value={option.id}>{option.name} ({option.currency})</option>
              ))}
            </select>
          </div>
          <label className="statement-file transaction-form-wide">
            <input
              accept=".pdf,.csv,.txt,.tsv,.xlsx,.xls,application/pdf,text/csv"
              aria-label="Statement file"
              onChange={(event) => setFile(event.target.files?.[0] ?? null)}
              type="file"
            />
            <span aria-hidden="true" className="statement-file-icon"><Icon name="download" size={22} /></span>
            <strong>{file ? file.name : "Choose your statement"}</strong>
            <span>{file ? "Tap to choose a different file" : "PDF, Excel or CSV from your bank or mobile money"}</span>
          </label>
          <p className="statement-privacy transaction-form-wide">
            <Icon name="shield" size={18} />
            <span>
              The file is read on this device and is never uploaded. FINWATCH receives only the transactions in it, and saves
              only the ones you tick. It never needs your bank password or PIN.
            </span>
          </p>
        </>
      )}

      {step === "columns" && table && (
        <>
          <p className="form-note transaction-form-wide">
            FINWATCH did not recognise the headings in this file. Point out the columns using these first lines.
          </p>
          <div className="statement-sample transaction-form-wide">
            <table>
              <tbody>
                {table.rows.slice(0, 6).map((row, index) => (
                  <tr key={index}>{row.map((cell, column) => <td key={column}>{cell}</td>)}</tr>
                ))}
              </tbody>
            </table>
          </div>
          {askedRoles.map(([role, label]) => (
            <div className="form-field" key={role}>
              <label className="field-label" htmlFor={`statement-${role}`}>{label}</label>
              <select
                className="select-control"
                id={`statement-${role}`}
                onChange={(event) => setColumns(({ [role]: _previous, ...others }) =>
                  event.target.value === "" ? others : { ...others, [role]: Number(event.target.value) })}
                value={columns[role] ?? ""}
              >
                <option value="">Not in this file</option>
                {Array.from({ length: Math.max(...table.rows.slice(0, 50).map((row) => row.length)) }, (_, column) => (
                  <option key={column} value={column}>
                    Column {column + 1}: {table.rows.map((row) => row[column]).find(Boolean)?.slice(0, 30) ?? "empty"}
                  </option>
                ))}
              </select>
            </div>
          ))}
        </>
      )}

      {step === "review" && read && account && (
        <>
          <p className="statement-summary transaction-form-wide" role="status">
            {notes(lines, read).map((note) => <span key={note}>{note}</span>)}
          </p>
          {read.unclearDates && (
            <fieldset className="transaction-type transaction-form-wide" disabled={checking}>
              <legend className="field-label">Dates in this file are written</legend>
              {(["dmy", "mdy"] as const).map((order) => (
                <label key={order}>
                  <input
                    checked={readLines(table!.rows, columns, order).lines[0]?.occurredOn === read.lines[0].occurredOn}
                    name="statement-dates"
                    onChange={() => void changeDateOrder(order)}
                    type="radio"
                  />
                  <span>{order === "dmy" ? "Day first" : "Month first"}</span>
                </label>
              ))}
            </fieldset>
          )}
          {dateError && <p className="form-error-message transaction-form-wide" role="alert">{dateError}</p>}
          <div className="statement-choose transaction-form-wide">
            <strong>{chosen.length} of {lines.length} ticked</strong>
            <Button
              onClick={() => setLines(lines.map((line) => ({
                ...line, chosen: chosen.length === 0 && line.status !== "IMPORTED" && line.occurredOn <= localDate(),
              })))}
              type="button"
              variant="quiet"
            >
              {chosen.length === 0 ? "Tick all" : "Untick all"}
            </Button>
          </div>
          <ul aria-label="Transactions in this statement" className="statement-lines transaction-form-wide">
            {lines.slice(0, shown).map((line) => (
              <StatementRow
                categories={categories}
                currency={account.currency}
                key={line.source}
                line={line}
                onChange={(changes) => change(line.source, changes)}
              />
            ))}
          </ul>
          {lines.length > shown && (
            <Button
              className="transaction-form-wide"
              onClick={() => setShown(shown + shownAtOnce)}
              type="button"
              variant="secondary"
            >
              Show {Math.min(shownAtOnce, lines.length - shown)} more
            </Button>
          )}
          {chosen.length > 0 && (
            <fieldset className="statement-balance transaction-form-wide">
              <legend className="field-label">Your {account.name} balance is {money(String(account.currentBalance))}</legend>
              <label>
                <input checked={!keepBalance} name="statement-balance" onChange={() => setKeepBalance(false)} type="radio" />
                <span><strong>These are not in it yet</strong>It becomes {money(balanceWith(chosen))}</span>
              </label>
              <label>
                <input checked={keepBalance} name="statement-balance" onChange={() => setKeepBalance(true)} type="radio" />
                <span><strong>It already includes these</strong>It stays {money(String(account.currentBalance))}</span>
              </label>
              {read.closingBalance && <p>The statement itself ends at {money(read.closingBalance)}.</p>}
            </fieldset>
          )}
        </>
      )}
    </FormDialog>
  );
}

function notes(lines: ReviewLine[], read: ReadStatement): string[] {
  const imported = lines.filter((line) => line.status === "IMPORTED").length;
  const similar = lines.filter((line) => line.status === "POSSIBLE_DUPLICATE").length;
  const unsure = lines.filter((line) => !line.sure).length;
  return [
    `Found ${lines.length} transaction${lines.length === 1 ? "" : "s"}. Nothing is saved yet.`,
    imported > 0 ? `${imported} imported before, so left out.` : "",
    similar > 0 ? `${similar} may already be recorded, so not ticked.` : "",
    unsure > 0 ? `${unsure} did not say if money came in or went out. Please check them.` : "",
    read.leftOut > 0 ? `${read.leftOut} dated line${read.leftOut === 1 ? " has" : "s have"} no amount FINWATCH could read.` : "",
  ].filter(Boolean);
}

function StatementRow({ line, currency, categories, onChange }: {
  line: ReviewLine;
  currency: string;
  categories: TransactionCategory[];
  onChange: (changes: Partial<ReviewLine>) => void;
}) {
  const incoming = line.type === "INCOME";
  const about = `${line.description || "transaction"} on ${formatDate(line.occurredOn)}`;
  const imported = line.status === "IMPORTED";
  const badge = imported ? "Imported before"
    : line.occurredOn > localDate() ? "Future date"
      : line.status === "POSSIBLE_DUPLICATE" ? "May be recorded already"
        : line.sure ? null : "Check in or out";
  return (
    <li className={line.chosen ? "" : "statement-line-off"}>
      <input
        aria-label={`Save ${about}`}
        checked={line.chosen}
        disabled={imported}
        onChange={(event) => onChange({ chosen: event.target.checked })}
        type="checkbox"
      />
      <input
        aria-label={`Description of ${formatDate(line.occurredOn)}, ${formatMoney(line.amount, currency)}`}
        className="statement-description"
        disabled={imported}
        maxLength={500}
        onChange={(event) => onChange({ description: event.target.value })}
        value={line.description}
      />
      <strong className={incoming ? "transaction-in" : ""}>{incoming ? "+" : "−"}{formatMoney(line.amount, currency)}</strong>
      <div>
        <span>{formatDate(line.occurredOn)}</span>
        {badge && <span className="statement-badge">{badge}</span>}
        {!imported && (
          <>
            <select
              aria-label={`Direction of ${about}`}
              onChange={(event) => onChange({
                type: event.target.value as StatementLine["type"], categoryId: null, sure: true,
              })}
              value={line.type}
            >
              <option value="INCOME">Money in</option>
              <option value="EXPENSE">Money out</option>
            </select>
            <select
              aria-label={`Category of ${about}`}
              onChange={(event) => onChange({ categoryId: event.target.value || null })}
              value={line.categoryId ?? ""}
            >
              <option value="">No category</option>
              {categories.filter((category) => category.kind === line.type).map((category) => (
                <option key={category.id} value={category.id}>{category.name}</option>
              ))}
            </select>
          </>
        )}
      </div>
    </li>
  );
}
