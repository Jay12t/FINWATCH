// The navigation item design is adapted from:
// From Uiverse.io by alexmaracinaru - https://uiverse.io/alexmaracinaru/brown-bobcat-65
// MIT License, Copyright (c) alexmaracinaru (Alex Maracinaru)
import { useRef } from "react";
import { useSlidingIndicator } from "../utils/useSlidingIndicator";
import { BrandMark } from "./BrandMark";
import { Icon } from "./Icon";
import { NavArrow } from "./NavArrow";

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

type NavigationIcon = "grid" | "wallet" | "credit-card" | "cash" | "briefcase" | "activity" | "sparkles" | "swap" | "settings";

const navigationGroups: {
  label: string;
  items: { label: AppSection; icon: NavigationIcon }[];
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
  const sidebar = useRef<HTMLElement>(null);
  const indicator = useSlidingIndicator(sidebar, ".nav-item-active", `${activeSection}:${collapsed}`);

  const navItem = (label: AppSection, icon: NavigationIcon) => (
    <button
      aria-label={label}
      aria-current={activeSection === label ? "page" : undefined}
      className={`nav-item${activeSection === label ? " nav-item-active" : ""}`}
      key={label}
      onClick={() => onNavigate(label)}
      title={collapsed ? label : undefined}
      type="button"
    >
      <Icon name={icon} size={19} />
      {!collapsed && <span>{label}</span>}
      <NavArrow />
    </button>
  );

  return (
      <aside
        ref={sidebar}
        className={`sidebar${collapsed ? " sidebar-collapsed" : ""}`}
        aria-label="Main navigation"
      >
        {indicator && <span aria-hidden="true" className="nav-indicator" style={indicator} />}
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
              {group.items.map((item) => navItem(item.label, item.icon))}
            </nav>
          </section>
        ))}

        <div className="sidebar-bottom">
          {navItem("Settings", "settings")}
        </div>
      </aside>
  );
}
