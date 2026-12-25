import { useCallback, useEffect, useLayoutEffect, useState } from "react";
import { ApiError } from "./api/client";
import { getCurrentUser, logout, type CurrentUser } from "./api/authApi";
import { AccountsPage } from "./components/AccountsPage";
import { AppShell } from "./components/AppShell";
import { AuthPage, type AuthView } from "./components/AuthPage";
import { Button } from "./components/Button";
import { EmptyState } from "./components/EmptyState";
import { Icon } from "./components/Icon";
import { LandingPage } from "./components/LandingPage";
import { OnboardingPage } from "./components/OnboardingPage";
import { PageHeader } from "./components/PageHeader";
import { PolicyPage } from "./components/PolicyPage";
import { ThemeOptions, type ThemePreference } from "./components/ThemeControl";
import { type AppSection } from "./components/Sidebar";
import "./styles.css";

const themeStorageKey = "finwatch.theme";
const sectionPaths: Record<AppSection, string> = {
  Overview: "/",
  Accounts: "/accounts",
  Transactions: "/transactions",
  Savings: "/savings",
  Investments: "/investments",
  Reports: "/reports",
  Insights: "/insights",
  Settings: "/settings",
};
const authPaths: Record<string, AuthView> = {
  "/login": "login",
  "/register": "register",
  "/password-recovery": "recovery",
  "/verify-email": "verify-email",
  "/reset-password": "reset-password",
};
const policyPaths = new Set(["/terms", "/privacy"]);

const sectionContent: Record<AppSection, {
  description: string;
  emptyTitle: string;
  emptyDescription: string;
}> = {
  Overview: {
    description: "A private view of the accounts you choose to track.",
    emptyTitle: "Your overview is being prepared",
    emptyDescription: "Your account summary will appear here when the required financial data is available. No sample balances or transactions are shown.",
  },
  Accounts: {
    description: "Manage the accounts you track in FINWATCH.",
    emptyTitle: "",
    emptyDescription: "",
  },
  Transactions: {
    description: "Review financial activity recorded in your ledger.",
    emptyTitle: "Transaction features are not available yet",
    emptyDescription: "The ledger foundation is in place, but transaction workflows and endpoints are not implemented. No sample transactions are shown.",
  },
  Savings: {
    description: "Keep your savings plans and progress in view.",
    emptyTitle: "Savings goals are not available yet",
    emptyDescription: "Savings goal tracking has not been implemented. FINWATCH will not show invented goals or balances.",
  },
  Investments: {
    description: "Review investment accounts you choose to track manually.",
    emptyTitle: "Investment tracking is not available yet",
    emptyDescription: "Investment views will use information you provide. No live market data, trading, or provider connection is available in this stage.",
  },
  Reports: {
    description: "Explore financial summaries built from your records.",
    emptyTitle: "Reports are not available yet",
    emptyDescription: "Reports will be shown when the required financial records and reporting capabilities are available.",
  },
  Insights: {
    description: "Understand patterns in your recorded financial activity.",
    emptyTitle: "Insights are not available yet",
    emptyDescription: "FINWATCH will only show insights based on available records. No sample patterns or generated advice are shown.",
  },
  Settings: {
    description: "Choose how FINWATCH looks and behaves.",
    emptyTitle: "",
    emptyDescription: "",
  },
};

function getStoredTheme(): ThemePreference {
  const storedTheme = window.localStorage.getItem(themeStorageKey);
  return storedTheme === "light" || storedTheme === "dark" ? storedTheme : "system";
}

function currentPath(): string {
  return `${window.location.pathname}${window.location.search}`;
}

function sectionForPath(path: string): AppSection {
  const pathname = path.split("?")[0];
  return (Object.entries(sectionPaths).find(([, candidate]) => candidate === pathname)?.[0] as AppSection | undefined)
    ?? "Overview";
}

function pathForSection(section: AppSection): string {
  return sectionPaths[section];
}

function SettingsPage({
  theme,
  onThemeChange,
}: {
  theme: ThemePreference;
  onThemeChange: (theme: ThemePreference) => void;
}) {
  return (
    <div className="settings-layout">
      <section className="settings-panel surface-card" aria-labelledby="appearance-heading">
        <div className="settings-panel-heading">
          <div className="settings-icon"><Icon name="sun" size={20} /></div>
          <div>
            <h2 id="appearance-heading">Appearance</h2>
            <p>Choose a theme for this device.</p>
          </div>
        </div>
        <ThemeOptions value={theme} onChange={onThemeChange} />
      </section>
      <section className="settings-panel surface-card settings-unavailable" aria-labelledby="more-settings-heading">
        <h2 id="more-settings-heading">More settings</h2>
        <p>Profile, security and notification preferences will be available in a later stage.</p>
      </section>
    </div>
  );
}

function SessionLoading() {
  return (
    <main className="session-state">
      <section aria-busy="true" className="session-failure surface-card" role="status">
        <span aria-hidden="true" className="empty-state-icon">
          <span className="loading-indicator" />
        </span>
        <h1>Checking your session</h1>
        <p>Connecting securely to your FINWATCH workspace.</p>
      </section>
    </main>
  );
}

function SessionFailure({ message, onRetry }: { message: string; onRetry: () => void }) {
  return (
    <main className="session-state">
      <section className="session-failure surface-card" role="alert">
        <span className="empty-state-icon"><Icon name="shield" size={21} /></span>
        <h1>FINWATCH is unavailable</h1>
        <p>{message}</p>
        <Button onClick={onRetry}>Try again</Button>
      </section>
    </main>
  );
}

export function App() {
  const [theme, setTheme] = useState<ThemePreference>(getStoredTheme);
  const [path, setPath] = useState(currentPath);
  const [user, setUser] = useState<CurrentUser | null>(null);
  const [sessionLoading, setSessionLoading] = useState(true);
  const [sessionError, setSessionError] = useState("");
  const [signOutPending, setSignOutPending] = useState(false);
  const [signOutError, setSignOutError] = useState("");

  const navigate = useCallback((nextPath: string, replace = false) => {
    if (replace) window.history.replaceState(null, "", nextPath);
    else window.history.pushState(null, "", nextPath);
    setPath(currentPath());
  }, []);

  const checkSession = useCallback(async () => {
    setSessionLoading(true);
    setSessionError("");
    try {
      setUser(await getCurrentUser());
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) {
        setUser(null);
      } else {
        setSessionError(error instanceof Error ? error.message : "Could not check your FINWATCH session.");
      }
    } finally {
      setSessionLoading(false);
    }
  }, []);

  useEffect(() => {
    void checkSession();
  }, [checkSession]);

  useEffect(() => {
    function syncPath() {
      setPath(currentPath());
    }
    window.addEventListener("popstate", syncPath);
    return () => window.removeEventListener("popstate", syncPath);
  }, []);

  useEffect(() => {
    if (sessionLoading || sessionError) return;
    const pathname = path.split("?")[0];
    if (!user && !authPaths[pathname] && !policyPaths.has(pathname) && pathname !== "/") {
      navigate("/login", true);
    } else if (user && ["login", "register", "recovery"].includes(authPaths[pathname] ?? "")) {
      navigate("/", true);
    }
  }, [navigate, path, sessionError, sessionLoading, user]);

  useLayoutEffect(() => {
    window.localStorage.setItem(themeStorageKey, theme);

    const systemTheme = window.matchMedia("(prefers-color-scheme: dark)");
    const applyTheme = () => {
      const useDarkTheme = theme === "dark" || (theme === "system" && systemTheme.matches);
      document.documentElement.dataset.theme = useDarkTheme ? "dark" : "light";
      document.querySelector('meta[name="theme-color"]')?.setAttribute(
        "content",
        useDarkTheme ? "#050505" : "#ffffff",
      );
    };

    applyTheme();
    if (theme !== "system") return;

    systemTheme.addEventListener("change", applyTheme);
    return () => systemTheme.removeEventListener("change", applyTheme);
  }, [theme]);

  const pathname = path.split("?")[0];
  const authView = authPaths[pathname];
  const isPublicRoute = pathname === "/" || Boolean(authView) || policyPaths.has(pathname);

  if (sessionLoading && !isPublicRoute) return <SessionLoading />;
  if (sessionError && !isPublicRoute) {
    return <SessionFailure message={sessionError} onRetry={() => void checkSession()} />;
  }

  if (!user) {
    if (policyPaths.has(pathname)) {
      return (
        <PolicyPage
          policy={pathname === "/terms" ? "terms" : "privacy"}
          onBack={() => navigate("/register")}
        />
      );
    }
    if (pathname === "/") {
      return (
        <LandingPage
          sessionNotice={sessionError}
          theme={theme}
          onNavigate={(nextPath) => navigate(nextPath)}
          onThemeChange={setTheme}
        />
      );
    }
    const view = authView ?? "login";
    return (
      <AuthPage
        key={`${view}:${path.split("?")[1] ?? ""}`}
        view={view}
        token={new URLSearchParams(path.split("?")[1] ?? "").get("token") ?? ""}
        email={new URLSearchParams(path.split("?")[1] ?? "").get("email") ?? ""}
        theme={theme}
        sessionNotice={sessionError}
        onNavigate={(nextPath) => navigate(nextPath)}
        onThemeChange={setTheme}
        onSignedIn={(currentUser) => {
          setUser(currentUser);
          navigate("/onboarding", true);
        }}
      />
    );
  }

  if (pathname === "/onboarding") {
    return <OnboardingPage onDone={() => navigate("/", true)} />;
  }

  const section = sectionForPath(path);
  const page = sectionContent[section];

  async function signOut() {
    setSignOutPending(true);
    setSignOutError("");
    try {
      await logout();
      setUser(null);
      navigate("/login", true);
    } catch (error) {
      setSignOutError(error instanceof Error ? error.message : "Could not sign out. Try again.");
    } finally {
      setSignOutPending(false);
    }
  }

  return (
    <AppShell
      activeSection={section}
      theme={theme}
      user={user}
      signOutPending={signOutPending}
      signOutError={signOutError}
      onSignOut={() => void signOut()}
      onNavigate={(nextSection) => navigate(pathForSection(nextSection))}
      onNavigateSettings={() => navigate(pathForSection("Settings"))}
      onThemeChange={setTheme}
    >
      <PageHeader title={section} description={page.description} />
      {section === "Settings" ? (
        <SettingsPage theme={theme} onThemeChange={setTheme} />
      ) : section === "Accounts" ? (
        <AccountsPage />
      ) : (
        <EmptyState
          title={page.emptyTitle}
          description={page.emptyDescription}
          kind={section}
        />
      )}
    </AppShell>
  );
}
