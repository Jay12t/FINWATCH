import { useEffect, useRef, useState, type ReactNode } from "react";
import type { CurrentUser } from "../api/authApi";
import { useSlidingIndicator } from "../utils/useSlidingIndicator";
import { useIsPhone } from "../utils/useIsPhone";
import { BrandMark } from "./BrandMark";
import { Icon } from "./Icon";
import { NavArrow } from "./NavArrow";
import { ProfileMenu } from "./ProfileMenu";
import { Sidebar, type AppSection } from "./Sidebar";
import { ThemeControl, type ThemePreference } from "./ThemeControl";

const mobileSections: AppSection[] = ["Overview", "Accounts", "Transactions"];
const moreSections: AppSection[] = ["Transfers", "Savings", "Investments", "Reports", "Insights", "Settings"];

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
  const [moreOpen, setMoreOpen] = useState(false);
  const bottomNav = useRef<HTMLElement>(null);
  const indicator = useSlidingIndicator(bottomNav, ".mobile-nav-active", activeSection);

  useEffect(() => {
    function closeOverlays(event: KeyboardEvent) {
      if (event.key === "Escape") {
        setMoreOpen(false);
      }
    }

    function closeOnOutsideTap(event: PointerEvent) {
      if (event.target instanceof Element
        && !event.target.closest(".mobile-more-navigation, .mobile-bottom-nav")) setMoreOpen(false);
    }

    window.addEventListener("keydown", closeOverlays);
    window.addEventListener("pointerdown", closeOnOutsideTap);
    return () => {
      window.removeEventListener("keydown", closeOverlays);
      window.removeEventListener("pointerdown", closeOnOutsideTap);
    };
  }, []);

  const isPhone = useIsPhone();

  function navigate(section: AppSection) {
    onNavigate(section);
    setMoreOpen(false);
  }

  return (
    <div className={`app-shell${collapsed ? " shell-collapsed" : ""}`}>
      <Sidebar
        activeSection={activeSection}
        collapsed={collapsed}
        onNavigate={navigate}
        onToggle={() => setCollapsed((value) => !value)}
      />

      <div className="app-content">
        <header className="topbar">
          <button aria-label="FINWATCH overview" className="topbar-logo" onClick={() => navigate("Overview")} type="button">
            <BrandMark />
            {isPhone && <span aria-hidden="true" className="brand-name">FINWATCH<span>.</span></span>}
          </button>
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

      <nav aria-label="Primary navigation" className="mobile-bottom-nav" ref={bottomNav}>
        {indicator && <span aria-hidden="true" className="nav-indicator" style={indicator} />}
        {mobileSections.map((section) => (
          <button
            className={`mobile-nav-item${activeSection === section ? " mobile-nav-active" : ""}`}
            key={section}
            aria-current={activeSection === section ? "page" : undefined}
            onClick={() => navigate(section)}
          >
            <Icon name={iconForSection(section)} size={19} />
            <span>{section}</span>
            <NavArrow />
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
          <NavArrow />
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
