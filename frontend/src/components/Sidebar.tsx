import { BrandMark } from "./BrandMark";
import { Icon } from "./Icon";

export type AppSection =
  | "Overview"
  | "Accounts"
  | "Transactions"
  | "Transfers"
  | "Savings"
  | "Investments"
  | "Reports"
  | "Insights"
  | "Settings";

interface SidebarProps {
  activeSection: AppSection;
  collapsed: boolean;
  onNavigate: (section: AppSection) => void;
  onToggle: () => void;
}

const navigationGroups: {
  label: string;
  items: { label: AppSection; icon: "grid" | "wallet" | "credit-card" | "cash" | "briefcase" | "activity" | "sparkles" | "swap" }[];
}[] = [
  {
    label: "WORKSPACE",
    items: [
      { label: "Overview", icon: "grid" },
      { label: "Accounts", icon: "wallet" },
      { label: "Transactions", icon: "credit-card" },
      { label: "Transfers", icon: "swap" },
    ],
  },
  {
    label: "PLAN",
    items: [
      { label: "Savings", icon: "cash" },
      { label: "Investments", icon: "briefcase" },
    ],
  },
  {
    label: "ANALYZE",
    items: [
      { label: "Reports", icon: "activity" },
      { label: "Insights", icon: "sparkles" },
    ],
  },
];

export function Sidebar({
  activeSection,
  collapsed,
  onNavigate,
  onToggle,
}: SidebarProps) {
  return (
      <aside
        className={`sidebar${collapsed ? " sidebar-collapsed" : ""}`}
        aria-label="Main navigation"
      >
        <div className="brand-row">
          <button className="brand" type="button" aria-label="FINWATCH overview" onClick={() => onNavigate("Overview")}>
            <BrandMark />
            {!collapsed && <span className="brand-name">FINWATCH<span>.</span></span>}
          </button>
          <button
            className="icon-button sidebar-collapse"
            aria-label={collapsed ? "Expand sidebar" : "Collapse sidebar"}
            title={collapsed ? "Expand sidebar" : "Collapse sidebar"}
            onClick={onToggle}
          >
            <Icon name="menu" />
          </button>
        </div>

        {navigationGroups.map((group) => (
          <section className="nav-group" key={group.label}>
            {!collapsed && <h2 className="nav-section-label">{group.label}</h2>}
            <nav className="nav-list" aria-label={group.label.toLowerCase()}>
              {group.items.map((item) => (
                <button
                  aria-label={item.label}
                  aria-current={activeSection === item.label ? "page" : undefined}
                  className={`nav-item${activeSection === item.label ? " nav-item-active" : ""}`}
                  key={item.label}
                  onClick={() => onNavigate(item.label)}
                  title={collapsed ? item.label : undefined}
                >
                  <Icon name={item.icon} size={19} />
                  {!collapsed && <span>{item.label}</span>}
                </button>
              ))}
            </nav>
          </section>
        ))}

        <div className="sidebar-bottom">
          <button
            aria-label="Settings"
            aria-current={activeSection === "Settings" ? "page" : undefined}
            className={`nav-item${activeSection === "Settings" ? " nav-item-active" : ""}`}
            onClick={() => onNavigate("Settings")}
            title={collapsed ? "Settings" : undefined}
          >
            <Icon name="settings" size={19} />
            {!collapsed && <span>Settings</span>}
          </button>
        </div>
      </aside>
  );
}
