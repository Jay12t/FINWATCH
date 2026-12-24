import { Icon } from "./Icon";

export type DashboardSection =
  | "Overview"
  | "Transactions"
  | "Accounts"
  | "Insights"
  | "Settings";

interface SidebarProps {
  activeSection: DashboardSection;
  collapsed: boolean;
  mobileOpen: boolean;
  onNavigate: (section: DashboardSection) => void;
  onToggle: () => void;
  onCloseMobile: () => void;
}

const primaryNavigation: {
  label: DashboardSection;
  icon: "grid" | "credit-card" | "wallet" | "activity";
}[] = [
  { label: "Overview", icon: "grid" },
  { label: "Transactions", icon: "credit-card" },
  { label: "Accounts", icon: "wallet" },
  { label: "Insights", icon: "activity" },
];

export function Sidebar({
  activeSection,
  collapsed,
  mobileOpen,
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
          <a className="brand" href="#overview" onClick={() => onNavigate("Overview")}>
            <span className="brand-mark" aria-hidden="true"><span /></span>
            {!collapsed && <span className="brand-name">finwatch<span>.</span></span>}
          </a>
          <button
            className="icon-button sidebar-collapse"
            aria-label={collapsed ? "Expand sidebar" : "Collapse sidebar"}
            title={collapsed ? "Expand sidebar" : "Collapse sidebar"}
            onClick={onToggle}
          >
            <Icon name="menu" />
          </button>
        </div>

        <div className="workspace-switcher">
          <div className="workspace-icon">A</div>
          {!collapsed && (
            <div className="workspace-copy">
              <span className="eyebrow">PERSONAL SPACE</span>
              <strong>My finances</strong>
            </div>
          )}
          {!collapsed && <Icon name="chevron-down" size={15} className="workspace-chevron" />}
        </div>

        <div className="nav-section-label">{!collapsed && "WORKSPACE"}</div>
        <nav className="nav-list" aria-label="Workspace">
          {primaryNavigation.map((item) => (
            <button
              key={item.label}
              className={`nav-item${activeSection === item.label ? " nav-item-active" : ""}`}
              aria-current={activeSection === item.label ? "page" : undefined}
              title={collapsed ? item.label : undefined}
              onClick={() => {
                onNavigate(item.label);
                onCloseMobile();
              }}
            >
              <Icon name={item.icon} size={19} />
              {!collapsed && <span>{item.label}</span>}
              {!collapsed && item.label === "Transactions" && (
                <span className="nav-count">12</span>
              )}
            </button>
          ))}
        </nav>

        <div className="nav-section-label nav-section-spaced">{!collapsed && "PREFERENCES"}</div>
        <nav className="nav-list" aria-label="Preferences">
          <button
            className={`nav-item${activeSection === "Settings" ? " nav-item-active" : ""}`}
            aria-current={activeSection === "Settings" ? "page" : undefined}
            title={collapsed ? "Settings" : undefined}
            onClick={() => {
              onNavigate("Settings");
              onCloseMobile();
            }}
          >
            <Icon name="settings" size={19} />
            {!collapsed && <span>Settings</span>}
          </button>
        </nav>

        <div className="sidebar-bottom">
          <div className="privacy-card">
            <span className="privacy-dot" />
            {!collapsed && (
              <div>
                <strong>Private by design</strong>
                <span>Your data stays yours</span>
              </div>
            )}
          </div>
          <button className="nav-item support-item" title={collapsed ? "Help & support" : undefined}>
            <Icon name="help" size={19} />
            {!collapsed && <span>Help & support</span>}
          </button>
        </div>
      </aside>
    </>
  );
}
