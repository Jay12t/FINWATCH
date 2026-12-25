import { Button } from "./Button";
import { Icon } from "./Icon";
import { ThemeControl, type ThemePreference } from "./ThemeControl";

interface LandingPageProps {
  sessionNotice: string;
  theme: ThemePreference;
  onNavigate: (path: string) => void;
  onThemeChange: (theme: ThemePreference) => void;
}

const accountKinds = [
  { icon: "credit-card" as const, label: "Bank accounts" },
  { icon: "cash" as const, label: "Mobile money & cash" },
  { icon: "wallet" as const, label: "Savings" },
  { icon: "briefcase" as const, label: "Investments" },
];

export function LandingPage({ sessionNotice, theme, onNavigate, onThemeChange }: LandingPageProps) {
  return (
    <main className="landing-page">
      <header className="landing-header">
        <button className="landing-brand" onClick={() => onNavigate("/")} type="button">
          <span className="brand-mark" aria-hidden="true"><span /></span>
          <span>FINWATCH<span className="brand-dot">.</span></span>
        </button>
        <nav className="landing-nav" aria-label="Main">
          <a href="#how-it-works">How it works</a>
          <a href="#principles">Our approach</a>
        </nav>
        <div className="landing-header-actions">
          <ThemeControl theme={theme} onThemeChange={onThemeChange} />
          <button className="landing-signin" onClick={() => onNavigate("/login")} type="button">Sign in</button>
          <Button className="landing-header-cta" onClick={() => onNavigate("/register")} type="button">
            Get started
          </Button>
        </div>
      </header>

      {sessionNotice && (
        <p className="landing-session-notice" role="status">{sessionNotice}</p>
      )}

      <section className="landing-hero">
        <div className="landing-hero-copy">
          <p className="page-eyebrow"><span className="landing-status-dot" /> YOUR FINANCIAL PICTURE, IN FOCUS</p>
          <h1>Know where you stand.<br /><span>On your terms.</span></h1>
          <p className="landing-hero-description">
            A clearer way to organize the financial accounts you choose to track—entered by you,
            kept in one thoughtful workspace.
          </p>
          <div className="landing-hero-actions">
            <Button onClick={() => onNavigate("/register")} type="button">
              Create your account <Icon name="arrow-right" size={17} />
            </Button>
            <button className="landing-text-action" onClick={() => onNavigate("/login")} type="button">
              I already have an account <Icon name="arrow-right" size={16} />
            </button>
          </div>
          <div className="landing-trust-note">
            <Icon name="shield" size={16} />
            <span>Manual account entry. No bank connection or imported data is implied.</span>
          </div>
        </div>

        <div className="landing-visual" aria-label="Account types you can organize in FINWATCH">
          <div className="landing-orbit landing-orbit-outer" aria-hidden="true" />
          <div className="landing-orbit landing-orbit-inner" aria-hidden="true" />
          <div className="landing-visual-card">
            <div className="landing-visual-top">
              <span className="landing-visual-mark" aria-hidden="true"><span /></span>
              <span className="landing-visual-label">YOUR FINANCIAL SPACE</span>
              <span className="landing-live-indicator"><span /> PRIVATE</span>
            </div>
            <div className="landing-visual-title">
              <span>One place for</span>
              <strong>the accounts you choose.</strong>
            </div>
            <div className="landing-account-kinds">
              {accountKinds.map(({ icon, label }) => (
                <div className="landing-account-kind" key={label}>
                  <span className="landing-account-kind-icon"><Icon name={icon} size={16} /></span>
                  <span>{label}</span>
                  <Icon className="landing-kind-check" name="arrow-right" size={14} />
                </div>
              ))}
            </div>
            <div className="landing-visual-foot">
              <span>YOU ADD THE INFORMATION</span>
              <span className="landing-visual-foot-line" />
              <span>YOU STAY IN CONTROL</span>
            </div>
          </div>
          <span className="landing-visual-glow" aria-hidden="true" />
        </div>
      </section>

      <section className="landing-principles" id="principles" aria-label="FINWATCH principles">
        <article className="landing-principle">
          <span className="landing-principle-number">01</span>
          <Icon name="plus" size={19} />
          <h2>Start with your accounts</h2>
          <p>Add bank, mobile money, cash, savings, investment or cryptocurrency accounts manually.</p>
        </article>
        <article className="landing-principle">
          <span className="landing-principle-number">02</span>
          <Icon name="grid" size={19} />
          <h2>Organize what matters</h2>
          <p>Choose which accounts are active and which belong in your financial tracking.</p>
        </article>
        <article className="landing-principle">
          <span className="landing-principle-number">03</span>
          <Icon name="shield" size={19} />
          <h2>Use your own records</h2>
          <p>FINWATCH won’t fill your workspace with fabricated balances, activity or market prices.</p>
        </article>
      </section>

      <section className="landing-how" id="how-it-works">
        <div className="landing-how-copy">
          <p className="page-eyebrow">A FINANCIAL WORKSPACE, NOT A TRADING APP</p>
          <h2>Built around your financial life.</h2>
          <p>
            FINWATCH focuses on the information you choose to record. Connect no providers;
            simply add accounts, set their currency and balance, and decide how you want to track them.
          </p>
        </div>
        <div className="landing-how-list">
          <div><Icon name="wallet" size={18} /><span>Assets and liabilities have a place.</span></div>
          <div><Icon name="activity" size={18} /><span>Account history stays separate from display preferences.</span></div>
          <div><Icon name="settings" size={18} /><span>Light, dark and system themes are ready to choose.</span></div>
        </div>
      </section>

      <section className="landing-final-cta">
        <div>
          <p className="page-eyebrow">A CLEARER VIEW STARTS WITH YOU</p>
          <h2>Bring your accounts into focus.</h2>
          <p>Create an account to begin organizing the financial information you provide.</p>
        </div>
        <Button onClick={() => onNavigate("/register")} type="button">
          Get started <Icon name="arrow-right" size={17} />
        </Button>
      </section>

      <footer className="landing-footer">
        <button className="landing-brand landing-footer-brand" onClick={() => onNavigate("/")} type="button">
          <span className="brand-mark" aria-hidden="true"><span /></span>
          <span>FINWATCH<span className="brand-dot">.</span></span>
        </button>
        <span>Personal finance intelligence, grounded in your own records.</span>
        <button onClick={() => onNavigate("/login")} type="button">Sign in <Icon name="arrow-right" size={14} /></button>
      </footer>
    </main>
  );
}
