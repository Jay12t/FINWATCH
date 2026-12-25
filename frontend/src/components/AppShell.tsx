import { useEffect, useState, type ReactNode } from "react";
import type { CurrentUser } from "../api/authApi";
import { Icon } from "./Icon";
import { ProfileMenu } from "./ProfileMenu";
import { Sidebar, type AppSection } from "./Sidebar";
import { ThemeControl, type ThemePreference } from "./ThemeControl";

const mobileSections: AppSection[] = ["Overview", "Accounts", "Transactions"];
const moreSections: AppSection[] = ["Savings", "Investments", "Reports", "Insights", "Settings"];

interface AppShellProps {
  activeSection: AppSection;
  children: ReactNode;
  onNavigate: (section: AppSection) => void;
  onThemeChange: (theme: ThemePreference) => void;
  onNavigateSettings: () => void;
  onSignOut: () => void;
  signOutError: string;
  signOutPending: boolean;
  theme: ThemePreference;
  user: CurrentUser;
}

export function AppShell({
  activeSection,
  children,
  onNavigate,
  onThemeChange,
  onNavigateSettings,
  onSignOut,
  signOutError,
  signOutPending,
  theme,
  user,
}: AppShellProps) {
  const [collapsed, setCollapsed] = useState(false);
  const [mobileSidebarOpen, setMobileSidebarOpen] = useState(false);
  const [moreOpen, setMoreOpen] = useState(false);

  useEffect(() => {
    function closeOverlays(event: KeyboardEvent) {
      if (event.key === "Escape") {
        setMobileSidebarOpen(false);
        setMoreOpen(false);
      }
    }

    window.addEventListener("keydown", closeOverlays);
    return () => window.removeEventListener("keydown", closeOverlays);
  }, []);

  function navigate(section: AppSection) {
    onNavigate(section);
    setMobileSidebarOpen(false);
    setMoreOpen(false);
  }

  return (
    <div className={`app-shell${collapsed ? " shell-collapsed" : ""}`}>
      <Sidebar
        activeSection={activeSection}
        collapsed={collapsed}
        mobileOpen={mobileSidebarOpen}
        workspaceName={user.displayName}
        onNavigate={navigate}
        onToggle={() => setCollapsed((value) => !value)}
        onCloseMobile={() => setMobileSidebarOpen(false)}
      />

      <div className="app-content">
        <header className="topbar">
          <button
            className="icon-button mobile-menu-button"
            aria-label="Open navigation"
            aria-expanded={mobileSidebarOpen}
            onClick={() => setMobileSidebarOpen(true)}
          >
            <Icon name="menu" />
          </button>
          <div className="topbar-title">
            <span className="topbar-context">FINWATCH</span>
            <span className="topbar-separator" aria-hidden="true">/</span>
            <span>{activeSection}</span>
          </div>
          <ThemeControl theme={theme} onThemeChange={onThemeChange} />
          <ProfileMenu
            user={user}
            signOutPending={signOutPending}
            signOutError={signOutError}
            onNavigateSettings={onNavigateSettings}
            onSignOut={onSignOut}
          />
        </header>

        <main className="page-content">
          <div className="page-content-inner">{children}</div>
        </main>
      </div>

      <nav className="mobile-bottom-nav" aria-label="Primary navigation">
        {mobileSections.map((section) => (
          <button
            className={`mobile-nav-item${activeSection === section ? " mobile-nav-active" : ""}`}
            key={section}
            aria-current={activeSection === section ? "page" : undefined}
            onClick={() => navigate(section)}
          >
            <Icon name={iconForSection(section)} size={19} />
            <span>{section}</span>
          </button>
        ))}
        <button
          className={`mobile-nav-item${moreSections.includes(activeSection) ? " mobile-nav-active" : ""}`}
          aria-expanded={moreOpen}
          aria-controls="mobile-more-navigation"
          onClick={() => setMoreOpen((value) => !value)}
        >
          <Icon name="more" size={19} />
          <span>More</span>
        </button>
      </nav>

      {moreOpen && (
        <nav
          className="mobile-more-navigation"
          id="mobile-more-navigation"
          aria-label="More navigation"
        >
          {moreSections.map((section) => (
            <button
              className={`mobile-more-item${activeSection === section ? " mobile-more-active" : ""}`}
              key={section}
              aria-current={activeSection === section ? "page" : undefined}
              onClick={() => navigate(section)}
            >
              <Icon name={iconForSection(section)} size={18} />
              <span>{section}</span>
              <Icon name="chevron-right" size={16} />
            </button>
          ))}
        </nav>
      )}
    </div>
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
