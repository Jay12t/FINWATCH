import { useEffect, useState } from "react";
import { listAccounts, type FinancialAccount } from "../api/accountApi";
import {
  getSavingsGoal,
  listSavingsMovements,
  setSavingsGoalStatus,
  type SavingsGoal,
  type SavingsGoalStatus,
  type SavingsMovementPage,
} from "../api/savingsApi";
import { formatDate } from "../utils/dates";
import { formatMoney, isZeroMoney } from "../utils/money";
import { dayName, groupByDay } from "../utils/days";
import { useIsPhone } from "../utils/useIsPhone";
import { Button } from "./Button";
import { Icon } from "./Icon";
import { Loading } from "./Loading";
import { SavingsGoalForm } from "./SavingsGoalForm";
import { SavingsMoneyForm } from "./SavingsMoneyForm";
import { canFundGoals, goalStatusLabels, timeLeft } from "./SavingsPage";
import { SavingsProgressBar } from "./SavingsProgressBar";
import { SavingsRing } from "./SavingsRing";

const pageSize = 25;

interface GoalData {
  goal: SavingsGoal;
  accounts: FinancialAccount[];
  movements: SavingsMovementPage;
}

function messageFrom(error: unknown): string {
  return error instanceof Error ? error.message : "FINWATCH could not complete this. Try again.";
}

export function SavingsGoalDetails({ goalId, onBack }: { goalId: string; onBack: () => void }) {
  const [data, setData] = useState<GoalData | null>(null);
  const [loadError, setLoadError] = useState("");
  const [actionError, setActionError] = useState("");
  const [notice, setNotice] = useState("");
  const [page, setPage] = useState(0);
  const [refreshCount, setRefreshCount] = useState(0);
  const [form, setForm] = useState<"contributions" | "withdrawals" | "edit" | null>(null);
  const [busy, setBusy] = useState(false);
  const isPhone = useIsPhone();

  const refresh = () => setRefreshCount((count) => count + 1);

  useEffect(() => {
    let current = true;
    setLoadError("");
    Promise.all([getSavingsGoal(goalId), listAccounts(), listSavingsMovements(goalId, page, pageSize)])
      .then(([goal, accounts, movements]) => {
        if (current) setData({ goal, accounts: accounts.filter(canFundGoals), movements });
      })
      .catch((error: unknown) => {
        if (current) setLoadError(messageFrom(error));
      });
    return () => {
      current = false;
    };
  }, [goalId, page, refreshCount]);

  const back = (
    <Button className="savings-back" onClick={onBack} type="button" variant="quiet">
      <Icon name="arrow-left" size={16} /> All goals
    </Button>
  );

  if (!data) {
    return (
      <section className="accounts-page" aria-label="Savings goal">
        {back}
        {loadError ? (
          <div className="accounts-load-error" role="alert">
            <p>{loadError}</p>
            <Button onClick={refresh} variant="secondary">Try again</Button>
          </div>
        ) : <Loading label="Loading this goal…" />}
      </section>
    );
  }

  const { goal, movements } = data;
  const accounts = data.accounts.filter((account) => account.currency === goal.currency);
  const open = goal.status === "ACTIVE" || goal.status === "PAUSED";
  const empty = isZeroMoney(goal.savedAmount);
  const reached = isZeroMoney(goal.remainingAmount);
  const money = (amount: string) => formatMoney(amount, goal.currency);

  async function changeStatus(status: SavingsGoalStatus, message: string) {
    setBusy(true);
    setActionError("");
    setNotice("");
    try {
      await setSavingsGoalStatus(goal.id, status);
      setNotice(message);
    } catch (error) {
      setActionError(messageFrom(error));
    } finally {
      setBusy(false);
      refresh();
    }
  }

  function cancelGoal() {
    if (!window.confirm(`Cancel “${goal.name}”? You cannot reopen a cancelled goal. Its history is kept.`)) return;
    void changeStatus("CANCELLED", "Goal cancelled.");
  }

  function showForm(next: typeof form) {
    setActionError("");
    setNotice("");
    setForm(next);
  }

  // The round buttons on phones. Rarer choices stay as ordinary buttons under the figures.
  const noAccount = accounts.length === 0;
  const phoneActions = [
    { label: "Add money", icon: "plus" as const, shown: goal.status === "ACTIVE", disabled: noAccount,
      onClick: () => showForm("contributions") },
    { label: "Withdraw", icon: "arrow-up" as const, shown: goal.status !== "CANCELLED" && !empty, disabled: noAccount,
      onClick: () => showForm("withdrawals") },
    { label: "Edit", icon: "pencil" as const, shown: open, disabled: false, onClick: () => showForm("edit") },
    { label: "Pause", icon: "pause" as const, shown: goal.status === "ACTIVE", disabled: false,
      onClick: () => void changeStatus("PAUSED", "Goal paused.") },
    { label: "Resume", icon: "play" as const, shown: goal.status === "PAUSED", disabled: false,
      onClick: () => void changeStatus("ACTIVE", "Goal resumed.") },
  ].filter((action) => action.shown);

  function saved(message: string) {
    setForm(null);
    setPage(0);
    setNotice(message);
    refresh();
  }

  function closeForm() {
    setForm(null);
    refresh();
  }

  return (
    <section className="accounts-page savings-goal-page" aria-label="Savings goal">
      {back}
      {loadError && <p className="accounts-message accounts-error" role="alert">{loadError}</p>}
      {actionError && <p className="accounts-message accounts-error" role="alert">{actionError}</p>}
      {notice && <p className="accounts-message accounts-success" role="status">{notice}</p>}

      <article className="savings-detail surface-card">
        <div className="savings-detail-heading">
          <div>
            <h2 className="accounts-heading">{goal.name}</h2>
            {goal.description && <p className="accounts-description">{goal.description}</p>}
          </div>
          <span className={`account-status${goal.status === "ACTIVE" || goal.status === "COMPLETED" ? " account-status-active" : ""}`}>
            {goalStatusLabels[goal.status]}
          </span>
        </div>

        {isPhone ? (
          <SavingsRing goal={goal}>
            <strong>{goal.percentComplete}%</strong>
            <span>{money(goal.savedAmount)}</span>
            <small>of {money(goal.targetAmount)}</small>
          </SavingsRing>
        ) : (
          <>
            <p className="account-balance-label">SAVED</p>
            <p className="account-balance">{money(goal.savedAmount)}</p>
            <SavingsProgressBar goal={goal} />
          </>
        )}

        {isPhone && phoneActions.length > 0 && (
          <div aria-label="Goal actions" className="phone-actions" role="group">
            {phoneActions.map((action) => (
              <button disabled={busy || action.disabled} key={action.label} onClick={action.onClick} type="button">
                <span><Icon name={action.icon} size={21} /></span>
                {action.label}
              </button>
            ))}
          </div>
        )}

        <dl className="savings-facts">
          <Fact label="Target" value={money(goal.targetAmount)} />
          <Fact label="Remaining" value={money(goal.remainingAmount)} />
          <Fact label="Total added" value={money(goal.contributedAmount)} />
          <Fact label="Total withdrawn" value={money(goal.withdrawnAmount)} />
          <Fact label="Target date" value={formatDate(goal.targetDate)} />
          {open && <Fact label="Time left" value={timeLeft(goal)} />}
          {open && goal.suggestedMonthlyContribution && (
            <Fact label="Suggested each month" value={money(goal.suggestedMonthlyContribution)} />
          )}
          <Fact label="Funding account" value={goal.fundingAccountName} />
        </dl>

        {open && reached && (
          <p className="accounts-message accounts-success">You reached your target. Mark this goal as complete when you are ready.</p>
        )}
        {open && accounts.length === 0 && (
          <p className="accounts-message">Activate an account that uses {goal.currency} to move money.</p>
        )}

        <div className="account-actions">
          {open && reached && (
            <Button disabled={busy} onClick={() => void changeStatus("COMPLETED", "Goal completed. Well done!")} variant="primary">
              Mark complete
            </Button>
          )}
          {!isPhone && goal.status === "ACTIVE" && (
            <Button
              disabled={busy || accounts.length === 0}
              onClick={() => showForm("contributions")}
              variant={reached ? "secondary" : "primary"}
            >
              Add money
            </Button>
          )}
          {!isPhone && goal.status !== "CANCELLED" && !empty && (
            <Button disabled={busy || accounts.length === 0} onClick={() => showForm("withdrawals")} variant="secondary">
              Withdraw
            </Button>
          )}
          {!isPhone && open && <Button disabled={busy} onClick={() => showForm("edit")} variant="secondary">Edit</Button>}
          {!isPhone && goal.status === "ACTIVE" && (
            <Button disabled={busy} onClick={() => void changeStatus("PAUSED", "Goal paused.")} variant="quiet">Pause</Button>
          )}
          {!isPhone && goal.status === "PAUSED" && (
            <Button disabled={busy} onClick={() => void changeStatus("ACTIVE", "Goal resumed.")} variant="secondary">Resume</Button>
          )}
          {goal.status === "COMPLETED" && (
            <Button disabled={busy} onClick={() => void changeStatus("ACTIVE", "Goal reopened.")} variant="quiet">Reopen</Button>
          )}
          {open && (
            <Button disabled={busy || !empty} onClick={cancelGoal} variant="quiet">Cancel goal</Button>
          )}
        </div>
        {open && !empty && <p className="field-hint">To cancel this goal, withdraw its money first.</p>}
      </article>

      <section className="savings-section" aria-label="Contribution history">
        <h3 className="savings-section-title">Contribution history</h3>
        {movements.items.length === 0 ? (
          <p className="accounts-message">No money has been added yet.</p>
        ) : isPhone ? (
          <div className="phone-days">
            {groupByDay(movements.items).map((day) => (
              <section aria-label={dayName(day.date)} key={day.date}>
                <h3>{dayName(day.date)}</h3>
                <ul className="surface-card">
                  {day.items.map((movement) => {
                    const added = movement.kind === "CONTRIBUTION";
                    return (
                      <li className="phone-record" key={movement.transactionId}>
                        <span aria-hidden="true" className={`transaction-icon${added ? " transaction-in" : ""}`}>
                          <Icon name={added ? "arrow-down" : "arrow-up"} size={17} />
                        </span>
                        <span className="phone-record-text">
                          <strong>{added ? "Added" : "Withdrawn"}</strong>
                          <span>{added ? "from" : "to"} {movement.accountName}</span>
                        </span>
                        <span className={`phone-record-amount${added ? " transaction-in" : ""}`}>
                          {added ? "+" : "−"}{formatMoney(movement.amount, movement.currency)}
                        </span>
                      </li>
                    );
                  })}
                </ul>
              </section>
            ))}
          </div>
        ) : (
          <ul className="transaction-list surface-card" aria-label="Money added and withdrawn">
            {movements.items.map((movement) => {
              const added = movement.kind === "CONTRIBUTION";
              return (
                <li className="transaction-row savings-movement" key={movement.transactionId}>
                  <span className={`transaction-icon${added ? " transaction-in" : ""}`} aria-hidden="true">
                    <Icon name={added ? "arrow-down" : "arrow-up"} size={17} />
                  </span>
                  <div className="transaction-summary">
                    <h3>{added ? "Added" : "Withdrawn"}</h3>
                    <p>{formatDate(movement.occurredOn)} · {added ? "From" : "To"} {movement.accountName}</p>
                  </div>
                  <p className={`transaction-amount${added ? " transaction-in" : ""}`}>
                    {added ? "+" : "−"}{formatMoney(movement.amount, movement.currency)}
                  </p>
                </li>
              );
            })}
          </ul>
        )}
        {(page > 0 || movements.totalItems > pageSize) && (
          <nav className="transaction-pages" aria-label="History pages">
            <Button disabled={page === 0} onClick={() => setPage(page - 1)} variant="secondary">Newer</Button>
            <span>Page {page + 1} of {Math.max(1, Math.ceil(movements.totalItems / pageSize))}</span>
            <Button
              disabled={(page + 1) * pageSize >= movements.totalItems}
              onClick={() => setPage(page + 1)}
              variant="secondary"
            >
              Older
            </Button>
          </nav>
        )}
      </section>

      {form === "edit" && (
        <SavingsGoalForm accounts={data.accounts} goal={goal} onClose={closeForm} onSaved={() => saved("Goal updated.")} />
      )}
      {(form === "contributions" || form === "withdrawals") && (
        <SavingsMoneyForm
          accounts={accounts}
          direction={form}
          goal={goal}
          onClose={closeForm}
          onSaved={() => saved(form === "contributions" ? "Money added to your goal." : "Money withdrawn.")}
        />
      )}
    </section>
  );
}

function Fact({ label, value }: { label: string; value: string }) {
  return (
    <div>
      <dt>{label}</dt>
      <dd>{value}</dd>
    </div>
  );
}
