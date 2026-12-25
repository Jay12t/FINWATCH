import { Icon } from "./Icon";

export type AppSection =
  | "Overview"
  | "Accounts"
  | "Transactions"
  | "Savings"
  | "Investments"
  | "Reports"
  | "Insights"
  | "Settings";

interface SidebarProps {
  activeSection: AppSection;
  collapsed: boolean;
  mobileOpen: boolean;
  workspaceName: string;
  onNavigate: (section: AppSection) => void;
  onToggle: () => void;
  onCloseMobile: () => void;
}

const navigationGroups: {
  label: string;
  items: { label: AppSection; icon: "grid" | "wallet" | "credit-card" | "cash" | "briefcase" | "activity" | "sparkles" }[];
}[] = [
  {
    label: "WORKSPACE",
    items: [
      { label: "Overview", icon: "grid" },
      { label: "Accounts", icon: "wallet" },
      { label: "Transactions", icon: "credit-card" },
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
  mobileOpen,
  workspaceName,
  onNavigate,
  onToggle,
  onCloseMobile,
}: SidebarProps) {
  return (
    <>
      {mobileOpen && (
        <button
          aria-label="Close navigation"
          className="sidebar-backdrop"
          onClick={onCloseMobile}
        />
      )}
      <aside
        className={`sidebar${collapsed ? " sidebar-collapsed" : ""}${mobileOpen ? " sidebar-mobile-open" : ""}`}
        aria-label="Main navigation"
      >
        <div className="brand-row">
          <button className="brand" type="button" aria-label="FINWATCH overview" onClick={() => onNavigate("Overview")}>
            <span className="brand-mark" aria-hidden="true"><span /></span>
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
          {mobileOpen && (
            <button
              className="icon-button sidebar-mobile-close"
              aria-label="Close navigation"
              onClick={onCloseMobile}
            >
              <Icon name="x" />
            </button>
          )}
        </div>

        <div className="workspace-switcher">
          <div className="workspace-icon" aria-hidden="true">F</div>
          {!collapsed && (
            <div className="workspace-copy">
              <span className="eyebrow">PERSONAL FINANCE</span>
              <strong>{workspaceName}</strong>
            </div>
          )}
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
                  onClick={() => {
                    onNavigate(item.label);
                    onCloseMobile();
                  }}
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
            onClick={() => {
              onNavigate("Settings");
              onCloseMobile();
            }}
            title={collapsed ? "Settings" : undefined}
          >
            <Icon name="settings" size={19} />
            {!collapsed && <span>Settings</span>}
          </button>
          {!collapsed && (
            <div className="sidebar-footer">
              <span className="sidebar-footer-mark" aria-hidden="true">F</span>
              <span>FINWATCH</span>
              <span className="sidebar-version">Personal finance</span>
            </div>
          )}
        </div>
      </aside>
    </>
  );
}
