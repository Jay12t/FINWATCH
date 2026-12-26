import { ActivityCard } from "./ActivityCard";
import { BenefitCard } from "./BenefitCard";
import { BrandReveal } from "./BrandReveal";
import { Button } from "./Button";
import { ThemeControl, type ThemePreference } from "./ThemeControl";
import { useIsPhone } from "../utils/useIsPhone";
import { WalletArt } from "./WalletArt";

interface LandingPageProps {
  sessionNotice: string;
  theme: ThemePreference;
  onNavigate: (path: string) => void;
  onThemeChange: (theme: ThemePreference) => void;
}

/** One screen: what it does, how it looks, and the way in. Details belong inside the app. */
export function LandingPage({ sessionNotice, theme, onNavigate, onThemeChange }: LandingPageProps) {
  const isPhone = useIsPhone();
  const createAccount = <Button onClick={() => onNavigate("/register")} type="button">Create your account</Button>;
  const signIn = <Button onClick={() => onNavigate("/login")} type="button" variant="secondary">Sign in</Button>;

  return (
    <main className="landing-page">
      <header className="landing-header">
        <BrandReveal onClick={() => onNavigate("/")} />
        <div className="landing-header-actions">
          <ThemeControl theme={theme} onThemeChange={onThemeChange} />
          {!isPhone && signIn}
        </div>
      </header>

      {sessionNotice && <p className="landing-session-notice" role="status">{sessionNotice}</p>}

      <section className="landing-hero">
        <div className="landing-copy">
          <h1>Know where your <span>money goes.</span></h1>
          <p>All your accounts, spending and savings goals in one clear view.</p>
          {!isPhone && createAccount}
          <small>You add your own accounts. No bank login needed.</small>
        </div>
        <WalletArt />
      </section>

      <div className="landing-cards">
        <BenefitCard onStart={() => onNavigate("/register")} />
        <ActivityCard />
      </div>

      <footer className="landing-footer">
        <button onClick={() => onNavigate("/terms")} type="button">Terms</button>
        <button onClick={() => onNavigate("/privacy")} type="button">Privacy</button>
      </footer>

      {/* On a phone the way in stays under the thumb, as in an app. */}
      {isPhone && <div className="landing-dock">{createAccount}{signIn}</div>}
    </main>
  );
}
