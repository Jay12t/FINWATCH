import type { ReactNode } from "react";
import type { SavingsGoal } from "../api/savingsApi";

/** A goal's progress as a ring, with whatever belongs in its middle. */
export function SavingsRing({ goal, children }: { goal: SavingsGoal; children: ReactNode }) {
  const percent = Number(goal.percentComplete);
  return (
    <div
      aria-label={`${goal.name} progress`}
      aria-valuemax={100}
      aria-valuemin={0}
      aria-valuenow={percent}
      className="savings-ring"
      role="progressbar"
    >
      <svg aria-hidden="true" viewBox="0 0 100 100">
        <circle cx="50" cy="50" r="44" />
        {percent > 0 && (
          <circle className="savings-ring-value" cx="50" cy="50" pathLength={100} r="44" strokeDasharray={`${percent} 100`} />
        )}
      </svg>
      <div>{children}</div>
    </div>
  );
}
