import type { SavingsGoal } from "../api/savingsApi";

export function SavingsProgressBar({ goal }: { goal: SavingsGoal }) {
  return (
    <div className="savings-progress">
      <div
        aria-label={`${goal.name} progress`}
        aria-valuemax={100}
        aria-valuemin={0}
        aria-valuenow={Number(goal.percentComplete)}
        className="savings-progress-track"
        role="progressbar"
      >
        <span style={{ width: `${goal.percentComplete}%` }} />
      </div>
      <strong>{goal.percentComplete}%</strong>
    </div>
  );
}
