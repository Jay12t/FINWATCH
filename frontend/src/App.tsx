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
import { OverviewPage } from "./components/OverviewPage";
import { PageHeader } from "./components/PageHeader";
import { PolicyPage } from "./components/PolicyPage";
import { SavingsPage } from "./components/SavingsPage";
import { SettingsPage } from "./components/SettingsPage";
import { TransactionsPage } from "./components/TransactionsPage";
import { type ThemePreference } from "./components/ThemeControl";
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
    emptyTitle: "",
    emptyDescription: "",
  },
  Accounts: {
    description: "Manage the accounts you track in FINWATCH.",
    emptyTitle: "",
    emptyDescription: "",
  },
  Transactions: {
    description: "Record income and expenses, and review your history.",
    emptyTitle: "",
    emptyDescription: "",
  },
  Savings: {
    description: "Keep your savings plans and progress in view.",
    emptyTitle: "",
    emptyDescription: "",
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
    description: "Your profile, preferences and account.",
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
  const [notice, setNotice] = useState("");
  const [signOutPending, setSignOutPending] = useState(false);
  const [signOutError, setSignOutError] = useState("");

  const navigate = useCallback((nextPath: string, replace = false) => {
    if (replace) window.history.replaceState(null, "", nextPath);
    else window.history.pushState(null, "", nextPath);
    setPath(currentPath());
  }, []);

  const refreshUser = useCallback(async () => setUser(await getCurrentUser()), []);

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
    } else if (user && !user.countryCode && pathname !== "/onboarding") {
      navigate("/onboarding", true);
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
          sessionNotice={sessionError || notice}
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
        sessionNotice={sessionError || notice}
        onNavigate={(nextPath) => navigate(nextPath)}
        onThemeChange={setTheme}
        onSignedIn={(currentUser) => {
          setUser(currentUser);
          setNotice("");
          navigate("/onboarding", true);
        }}
      />
    );
  }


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

  // Users who registered before a country was required must choose one before anything else.
  if (pathname === "/onboarding" || !user.countryCode) {
    return (
      <OnboardingPage
        countryCode={user.countryCode}
        signOutError={signOutError}
        signOutPending={signOutPending}
        onCountrySaved={refreshUser}
        onDone={() => navigate("/", true)}
        onSignOut={() => void signOut()}
      />
    );
  }

  const section = sectionForPath(path);
  const page = sectionContent[section];
  const accountParameter = new URLSearchParams(path.split("?")[1] ?? "").get("account") ?? "";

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
      {section === "Overview" ? (
        <OverviewPage
          holderName={user.displayName}
          onOpenAccount={(id) => navigate(`${pathForSection("Accounts")}?account=${encodeURIComponent(id)}`)}
          onOpenAccounts={() => navigate(pathForSection("Accounts"))}
          onOpenSavings={() => navigate(pathForSection("Savings"))}
          onOpenTransactions={() => navigate(pathForSection("Transactions"))}
        />
      ) : section === "Settings" ? (
        <SettingsPage
          theme={theme}
          user={user}
          onAccountDeleted={() => {
            setUser(null);
            setNotice("Your FINWATCH account and all its data have been deleted.");
            navigate("/login", true);
          }}
          onCountrySaved={refreshUser}
          onThemeChange={setTheme}
        />
      ) : section === "Accounts" ? (
        <AccountsPage
          defaultCurrency={user.defaultCurrency ?? ""}
          holderName={user.displayName}
          initialAccountId={accountParameter}
          onOpenTransactions={(id) =>
            navigate(`${pathForSection("Transactions")}?account=${encodeURIComponent(id)}`)}
        />
      ) : section === "Transactions" ? (
        <TransactionsPage
          initialAccountId={accountParameter}
          key={accountParameter}
          onOpenAccounts={() => navigate(pathForSection("Accounts"))}
        />
      ) : section === "Savings" ? (
        <SavingsPage
          goalId={new URLSearchParams(path.split("?")[1] ?? "").get("goal") ?? ""}
          onOpenAccounts={() => navigate(pathForSection("Accounts"))}
          onOpenGoal={(goalId) => navigate(goalId
            ? `${pathForSection("Savings")}?goal=${encodeURIComponent(goalId)}`
            : pathForSection("Savings"))}
        />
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
