import type { SavingsGoal } from "../api/savingsApi";
import { formatDate } from "../utils/dates";
import { formatMoney, isZeroMoney } from "../utils/money";
import { Icon } from "./Icon";
import { goalStatusLabels, timeLeft } from "./SavingsPage";
import { SavingsRing } from "./SavingsRing";

/** A goal at a glance: tap it to open it, or move money without leaving the list. */
export function PhoneGoalCard({ goal, canMoveMoney, onOpen, onMoveMoney }: {
  goal: SavingsGoal;
  /** False when no active account uses the goal's currency. */
  canMoveMoney: boolean;
  onOpen: () => void;
  onMoveMoney: (direction: "contributions" | "withdrawals") => void;
}) {
  const open = goal.status === "ACTIVE" || goal.status === "PAUSED";
  const reached = isZeroMoney(goal.remainingAmount);
  const canAdd = goal.status === "ACTIVE" && !reached;
  const canWithdraw = goal.status !== "CANCELLED" && !isZeroMoney(goal.savedAmount);

  return (
    <article className="phone-goal surface-card">
      <button aria-label={`Open ${goal.name}`} className="phone-goal-open" onClick={onOpen} type="button" />
      <SavingsRing goal={goal}><strong>{goal.percentComplete}%</strong></SavingsRing>
      <div className="phone-goal-text">
        <h3>{goal.name}</h3>
        <p className="phone-goal-saved">{formatMoney(goal.savedAmount, goal.currency)}</p>
        <p>of {formatMoney(goal.targetAmount, goal.currency)}</p>
        <p className="phone-goal-note">
          {goal.status === "ACTIVE"
            ? reached ? "Target reached" : timeLeft(goal)
            : open ? goalStatusLabels[goal.status] : `Target date ${formatDate(goal.targetDate)}`}
        </p>
      </div>
      {(canAdd || canWithdraw) && (
        <div className="phone-goal-actions">
          {canAdd && (
            <button
              aria-label={`Add money to ${goal.name}`}
              className="phone-goal-add"
              disabled={!canMoveMoney}
              onClick={() => onMoveMoney("contributions")}
              type="button"
            >
              <Icon name="plus" size={17} /> Add
            </button>
          )}
          {canWithdraw && (
            <button
              aria-label={`Withdraw from ${goal.name}`}
              disabled={!canMoveMoney}
              onClick={() => onMoveMoney("withdrawals")}
              type="button"
            >
              <Icon name="arrow-up" size={17} /> Withdraw
            </button>
          )}
        </div>
      )}
    </article>
  );
}
