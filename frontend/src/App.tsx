import { useCallback, useEffect, useLayoutEffect, useState } from "react";
import { ApiError } from "./api/client";
import type { Approval } from "./api/connectionApi";
import { getCurrentUser, logout, type CurrentUser } from "./api/authApi";
import { AccountsPage } from "./components/AccountsPage";
import { AppShell } from "./components/AppShell";
import { AuthPage, type AuthView } from "./components/AuthPage";
import { Button } from "./components/Button";
import { EmptyState } from "./components/EmptyState";
import { Icon } from "./components/Icon";
import { InsightsPage } from "./components/InsightsPage";
import { InvestmentsPage } from "./components/InvestmentsPage";
import { LandingPage } from "./components/LandingPage";
import { OnboardingPage } from "./components/OnboardingPage";
import { OverviewPage } from "./components/OverviewPage";
import { PageHeader } from "./components/PageHeader";
import { PolicyPage } from "./components/PolicyPage";
import { SavingsPage } from "./components/SavingsPage";
import { ReportsPage } from "./components/ReportsPage";
import { ReviewPage } from "./components/ReviewPage";
import { SettingsPage } from "./components/SettingsPage";
import { TransfersPage } from "./components/TransfersPage";
import { Loading } from "./components/Loading";
import { TransactionsPage } from "./components/TransactionsPage";
import { type ThemePreference } from "./components/ThemeControl";
import { type AppSection } from "./components/Sidebar";
import "./styles.css";

const themeStorageKey = "finwatch.theme";
const sectionPaths: Record<AppSection, string> = {
  Overview: "/",
  Accounts: "/accounts",
  Transactions: "/transactions",
  Transfers: "/transfers",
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
/** Where an institution sends the person back to. */
const returnPath = "/accounts/connected";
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
    description: "",
    emptyTitle: "",
    emptyDescription: "",
  },
  Transactions: {
    description: "",
    emptyTitle: "",
    emptyDescription: "",
  },
  Transfers: {
    description: "",
    emptyTitle: "",
    emptyDescription: "",
  },
  Savings: {
    description: "",
    emptyTitle: "",
    emptyDescription: "",
  },
  Investments: {
    description: "What you own, at the latest prices.",
    emptyTitle: "",
    emptyDescription: "",
  },
  Reports: {
    description: "What came in, went out and was saved, for any period.",
    emptyTitle: "",
    emptyDescription: "",
  },
  Insights: {
    description: "Patterns in your own income and spending.",
    emptyTitle: "",
    emptyDescription: "",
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
  return <main aria-busy="true" className="session-state"><Loading label="Opening…" /></main>;
}

function SessionFailure({ message, onRetry }: { message: string; onRetry: () => void }) {
  return (
    <main className="session-state">
      <section className="session-failure surface-card" role="alert">
        <span className="empty-state-icon"><Icon name="shield" size={21} /></span>
        <h1>We can’t connect right now</h1>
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
  // What an institution sent back. It is taken out of the address at once and kept only in memory.
  const [approval, setApproval] = useState<Approval | null>(null);
  // The page whose form a shortcut on Overview asked for.
  const [openFormOn, setOpenFormOn] = useState<"" | "Transactions" | "Transfers">("");
  const [signOutPending, setSignOutPending] = useState(false);
  const [signOutError, setSignOutError] = useState("");

  const navigate = useCallback((nextPath: string, replace = false) => {
    if (replace) window.history.replaceState(null, "", nextPath);
    else window.history.pushState(null, "", nextPath);
    // A newly opened page starts at its top, not where the last one was scrolled to.
    document.documentElement.scrollTo?.({ top: 0, behavior: "instant" });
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
        setSessionError(error instanceof Error ? error.message : "Could not check your session.");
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
    const authView = authPaths[pathname];
    if (!user && !authPaths[pathname] && !policyPaths.has(pathname) && pathname !== "/") {
      navigate("/login", true);
    } else if (user && !user.countryCode && pathname !== "/onboarding" && authView !== "reset-password") {
      navigate("/onboarding", true);
    } else if (user && ["login", "register", "recovery"].includes(authPaths[pathname] ?? "")) {
      navigate("/", true);
    }
  }, [navigate, path, sessionError, sessionLoading, user]);

  useEffect(() => {
    if (window.location.pathname !== returnPath) return;
    const answer = new URLSearchParams(window.location.search);
    const state = answer.get("state");
    if (state) setApproval({ state, code: answer.get("code"), issuer: answer.get("iss") });
    navigate(sectionPaths.Accounts, true);
  }, [navigate]);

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

  // The home address is the landing page or Overview, so wait to know which instead of flashing one.
  if (sessionLoading && (!isPublicRoute || pathname === "/")) return <SessionLoading />;
  if (sessionError && !isPublicRoute) {
    return <SessionFailure message={sessionError} onRetry={() => void checkSession()} />;
  }

  if (policyPaths.has(pathname)) {
    return (
      <PolicyPage
        policy={pathname === "/terms" ? "terms" : "privacy"}
        onBack={() => navigate("/")}
        onOpen={(policy) => navigate(`/${policy}`)}
      />
    );
  }

  // A reset link must open its page even in a browser that is already signed in.
  if (!user || authView === "reset-password") {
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
        onPasswordReset={() => setUser(null)}
        onSignedIn={(currentUser) => {
          setUser(currentUser);
          setNotice("");
          navigate(currentUser.countryCode ? "/" : "/onboarding", true);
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
          defaultCurrency={user.defaultCurrency ?? ""}
          holderName={user.displayName}
          onOpenAccount={(id) => navigate(`${pathForSection("Accounts")}?account=${encodeURIComponent(id)}`)}
          onOpenAccounts={() => navigate(pathForSection("Accounts"))}
          onAddTransaction={() => {
            setOpenFormOn("Transactions");
            navigate(pathForSection("Transactions"));
          }}
          onOpenReports={() => navigate(pathForSection("Reports"))}
          onOpenTransfers={() => {
            setOpenFormOn("Transfers");
            navigate(pathForSection("Transfers"));
          }}
          onOpenSavings={() => navigate(pathForSection("Savings"))}
          onOpenTransactions={() => navigate(pathForSection("Transactions"))}
        />
      ) : section === "Settings" ? (
        <SettingsPage
          theme={theme}
          user={user}
          onAccountDeleted={() => {
            setUser(null);
            setNotice("Your account and all its data have been deleted.");
            navigate("/login", true);
          }}
          onCountrySaved={refreshUser}
          onOpenSetup={() => navigate("/onboarding")}
          onThemeChange={setTheme}
        />
      ) : section === "Accounts" && new URLSearchParams(path.split("?")[1] ?? "").has("review") ? (
        <ReviewPage onBack={() => navigate(pathForSection("Accounts"))} />
      ) : section === "Accounts" ? (
        <AccountsPage
          approval={approval}
          onApprovalUsed={() => setApproval(null)}
          onOpenReview={() => navigate(`${pathForSection("Accounts")}?review`)}
          countryCode={user.countryCode ?? ""}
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
          onStarted={() => setOpenFormOn("")}
          startAdding={openFormOn === "Transactions"}
          onOpenAccounts={() => navigate(pathForSection("Accounts"))}
        />
      ) : section === "Transfers" ? (
        <TransfersPage
          onOpenAccounts={() => navigate(pathForSection("Accounts"))}
          onStarted={() => setOpenFormOn("")}
          startAdding={openFormOn === "Transfers"}
        />
      ) : section === "Reports" ? (
        <ReportsPage onOpenAccounts={() => navigate(pathForSection("Accounts"))} />
      ) : section === "Insights" ? (
        <InsightsPage
          onOpenAccounts={() => navigate(pathForSection("Accounts"))}
          onOpenTransactions={() => navigate(pathForSection("Transactions"))}
        />
      ) : section === "Investments" ? (
        <InvestmentsPage defaultCurrency={user.defaultCurrency ?? ""} />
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
