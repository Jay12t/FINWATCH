import { useEffect, useState } from "react";
import { listAccounts, type FinancialAccount } from "../api/accountApi";
import {
  getSavingsOverview,
  type SavingsGoal,
  type SavingsGoalStatus,
  type SavingsOverview,
} from "../api/savingsApi";
import { formatDate } from "../utils/dates";
import { formatMoney, isZeroMoney } from "../utils/money";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { SavingsGoalDetails } from "./SavingsGoalDetails";
import { SavingsGoalForm } from "./SavingsGoalForm";
import { SavingsProgressBar } from "./SavingsProgressBar";

export const goalStatusLabels: Record<SavingsGoalStatus, string> = {
  ACTIVE: "Active",
  PAUSED: "Paused",
  COMPLETED: "Completed",
  CANCELLED: "Cancelled",
};

interface SavingsPageProps {
  /** The goal to show in detail, or an empty string for the overview. */
  goalId: string;
  onOpenGoal: (goalId: string) => void;
  onOpenAccounts: () => void;
}

/** Savings can only be held in accounts that hold money, so debts are left out. */
export function canFundGoals(account: FinancialAccount): boolean {
  return account.status === "ACTIVE" && account.accountClass === "ASSET";
}

export function timeLeft(goal: SavingsGoal): string {
  if (goal.daysRemaining === 0) return "Target date reached";
  return goal.daysRemaining === 1 ? "1 day left" : `${goal.daysRemaining} days left`;
}

export function SavingsPage({ goalId, onOpenGoal, onOpenAccounts }: SavingsPageProps) {
  return goalId
    ? <SavingsGoalDetails goalId={goalId} key={goalId} onBack={() => onOpenGoal("")} />
    : <SavingsOverviewPage onOpenAccounts={onOpenAccounts} onOpenGoal={onOpenGoal} />;
}

function SavingsOverviewPage({ onOpenGoal, onOpenAccounts }: Omit<SavingsPageProps, "goalId">) {
  const [data, setData] = useState<{ overview: SavingsOverview; accounts: FinancialAccount[] } | null>(null);
  const [loadError, setLoadError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const [creating, setCreating] = useState(false);

  useEffect(() => {
    let current = true;
    setLoadError("");
    Promise.all([getSavingsOverview(), listAccounts()])
      .then(([overview, accounts]) => {
        if (current) setData({ overview, accounts: accounts.filter(canFundGoals) });
      })
      .catch((error: unknown) => {
        if (current) setLoadError(error instanceof Error ? error.message : "Your goals could not be loaded.");
      });
    return () => {
      current = false;
    };
  }, [attempt]);

  if (loadError) {
    return (
      <div className="accounts-load-error" role="alert">
        <p>{loadError}</p>
        <Button onClick={() => setAttempt(attempt + 1)} variant="secondary">Try again</Button>
      </div>
    );
  }
  if (!data) return <div className="accounts-loading" role="status">Loading your savings goals…</div>;

  const { goals, totals } = data.overview;
  const canCreate = data.accounts.length > 0;
  const sections = [
    { title: "Active goals", goals: goals.filter((goal) => goal.status === "ACTIVE" || goal.status === "PAUSED") },
    { title: "Completed goals", goals: goals.filter((goal) => goal.status === "COMPLETED") },
    { title: "Cancelled goals", goals: goals.filter((goal) => goal.status === "CANCELLED") },
  ].filter((section) => section.goals.length > 0);

  return (
    <section className="accounts-page" aria-label="Savings goals">
      <div className="accounts-toolbar">
        <div>
          <p className="page-eyebrow">YOUR SAVINGS GOALS</p>
          <h2 className="accounts-heading">Overview</h2>
          <p className="accounts-description">Money in a goal is still yours. It moves out of the account and into the goal.</p>
        </div>
        {canCreate && goals.length > 0 && (
          <Button onClick={() => setCreating(true)}><Icon name="plus" size={17} /> New goal</Button>
        )}
      </div>

      {totals.length > 0 && (
        <div className="savings-totals">
          {totals.map((total) => (
            <dl className="savings-total surface-card" key={total.currency}>
              <div>
                <dt>Saved in goals</dt>
                <dd>{formatMoney(total.savedAmount, total.currency)}</dd>
              </div>
              <div>
                <dt>Still to save</dt>
                <dd>{formatMoney(total.remainingAmount, total.currency)}</dd>
              </div>
            </dl>
          ))}
        </div>
      )}

      {!canCreate && goals.length > 0 && (
        <p className="accounts-message">Activate an account that holds money to create new goals.</p>
      )}
      {goals.length === 0 && (canCreate ? (
        <EmptyState
          title="No savings goals yet"
          description="Choose something to save for, set a target and a date, and add money when you are ready."
          kind="Savings"
        >
          <Button onClick={() => setCreating(true)}><Icon name="plus" size={17} /> Create your first goal</Button>
        </EmptyState>
      ) : (
        <EmptyState
          title="Add an account first"
          description="Goals are funded from your accounts. Add an active account that holds money, then create a goal here."
          kind="Savings"
        >
          <Button onClick={onOpenAccounts}>Go to accounts</Button>
        </EmptyState>
      ))}

      {sections.map((section) => (
        <section className="savings-section" key={section.title} aria-label={section.title}>
          <h3 className="savings-section-title">{section.title}</h3>
          <div className="account-grid">
            {section.goals.map((goal) => (
              <GoalCard goal={goal} key={goal.id} onOpen={() => onOpenGoal(goal.id)} />
            ))}
          </div>
        </section>
      ))}

      {creating && (
        <SavingsGoalForm
          accounts={data.accounts}
          onClose={() => {
            setCreating(false);
            setAttempt(attempt + 1);
          }}
          onSaved={(goal) => onOpenGoal(goal.id)}
        />
      )}
    </section>
  );
}

function GoalCard({ goal, onOpen }: { goal: SavingsGoal; onOpen: () => void }) {
  const open = goal.status === "ACTIVE" || goal.status === "PAUSED";
  return (
    <article className="account-card surface-card">
      <div className="account-card-heading">
        <span className="account-type-icon" aria-hidden="true"><Icon name="cash" size={19} /></span>
        <div className="account-name-block">
          <h3>{goal.name}</h3>
          <p>{open ? `${formatDate(goal.targetDate)} · ${timeLeft(goal)}` : `Target date ${formatDate(goal.targetDate)}`}</p>
        </div>
        <span className={`account-status${goal.status === "ACTIVE" || goal.status === "COMPLETED" ? " account-status-active" : ""}`}>
          {goalStatusLabels[goal.status]}
        </span>
      </div>
      <p className="account-balance-label">SAVED</p>
      <p className="account-balance">{formatMoney(goal.savedAmount, goal.currency)}</p>
      <p className="savings-of-target">of {formatMoney(goal.targetAmount, goal.currency)}</p>
      <SavingsProgressBar goal={goal} />
      <div className="account-meta">
        <span>
          {isZeroMoney(goal.remainingAmount)
            ? "Target reached"
            : `${formatMoney(goal.remainingAmount, goal.currency)} to go`}
        </span>
      </div>
      <div className="account-actions">
        <Button aria-label={`Open ${goal.name}`} onClick={onOpen} variant="secondary">Open goal</Button>
      </div>
    </article>
  );
}
