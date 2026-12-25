import type { ReactNode } from "react";
import { Icon } from "./Icon";
import type { AppSection } from "./Sidebar";

interface EmptyStateProps {
  title: string;
  description: string;
  kind: AppSection;
  children?: ReactNode;
}

export function EmptyState({ title, description, kind, children }: EmptyStateProps) {
  return (
    <section className="empty-state-panel" aria-labelledby="empty-state-title">
      <div className="empty-state-icon" aria-hidden="true">
        <Icon name={iconForSection(kind)} size={23} />
      </div>
      <h2 id="empty-state-title">{title}</h2>
      <p>{description}</p>
      {children && <div className="empty-state-actions">{children}</div>}
    </section>
  );
}

function iconForSection(section: AppSection) {
  switch (section) {
    case "Overview":
      return "grid";
    case "Accounts":
      return "wallet";
    case "Transactions":
      return "credit-card";
    case "Transfers":
      return "swap";
    case "Savings":
      return "cash";
    case "Investments":
      return "briefcase";
    case "Reports":
      return "activity";
    case "Insights":
      return "sparkles";
    case "Settings":
      return "settings";
  }
}
