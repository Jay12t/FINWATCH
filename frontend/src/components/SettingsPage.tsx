import { useState, type FormEvent, type ReactNode } from "react";
import { saveCountryOfResidence, type CurrentUser } from "../api/authApi";
import { Button } from "./Button";
import { ChangePasswordDialog } from "./ChangePasswordDialog";
import { CountrySelect } from "./CountrySelect";
import { DeleteAccountDialog } from "./DeleteAccountDialog";
import { PasskeySettings } from "./PasskeySettings";
import { SignInHistory } from "./SignInHistory";
import { ThemeOptions, type ThemePreference } from "./ThemeControl";

interface SettingsPageProps {
  theme: ThemePreference;
  user: CurrentUser;
  onAccountDeleted: () => void;
  onCountrySaved: () => Promise<void>;
  onOpenSetup: () => void;
  onThemeChange: (theme: ThemePreference) => void;
}

export function SettingsPage({
  theme, user, onAccountDeleted, onCountrySaved, onOpenSetup, onThemeChange,
}: SettingsPageProps) {
  const [deleting, setDeleting] = useState(false);
  const [changingPassword, setChangingPassword] = useState(false);
  const [passwordChanged, setPasswordChanged] = useState(false);
  // Raised when a password or passkey changes, because the history then has a new line.
  const [securityChanges, setSecurityChanges] = useState(0);

  return (
    <div className="settings-layout">
      <div className="settings-group surface-card">
        <SettingsRow description="The name and email you signed up with." id="profile" title="Profile">
          <div className="settings-profile">
            <span aria-hidden="true" className="settings-avatar">{user.displayName.slice(0, 1).toUpperCase()}</span>
            <div>
              <p className="settings-profile-name">{user.displayName}</p>
              <p className="settings-profile-email">{user.email}</p>
            </div>
            <span className="account-status account-status-active">Email verified</span>
          </div>
        </SettingsRow>
        <SettingsRow
          description="Sets the currency suggested for new accounts. Your existing accounts do not change."
          id="country"
          title="Country"
        >
          <CountryForm countryCode={user.countryCode ?? ""} onSaved={onCountrySaved} />
        </SettingsRow>
        <SettingsRow
          description="Changing your password signs out your other devices."
          id="password"
          title="Password"
        >
          <div className="settings-security">
            <Button
              onClick={() => {
                setPasswordChanged(false);
                setChangingPassword(true);
              }}
              type="button"
              variant="secondary"
            >
              Change password
            </Button>
            {passwordChanged && (
              <p className="settings-notice" role="status">Password changed. Your other devices are signed out.</p>
            )}
          </div>
        </SettingsRow>
        <SettingsRow
          description="Sign in with your face, fingerprint or device PIN. Your password keeps working."
          id="passkeys"
          title="Passkeys"
        >
          <PasskeySettings onChanged={() => setSecurityChanges((count) => count + 1)} />
        </SettingsRow>
        <SettingsRow
          description="When your account was opened in the last 90 days, and on what kind of device."
          id="sign-ins"
          title="Sign-in history"
        >
          <SignInHistory key={securityChanges} />
        </SettingsRow>
        <SettingsRow
          description="An optional question that adds a check when you reset a forgotten password."
          id="security"
          title="Password recovery"
        >
          <Button onClick={onOpenSetup} type="button" variant="secondary">Set up recovery question</Button>
        </SettingsRow>
        <SettingsRow description="Choose a theme for this device." id="appearance" title="Appearance">
          <ThemeOptions value={theme} onChange={onThemeChange} />
        </SettingsRow>
      </div>

      <div className="settings-group settings-danger surface-card">
        <SettingsRow
          description="Permanently erases your profile, accounts, transactions and savings goals."
          id="delete"
          title="Delete account"
        >
          <Button onClick={() => setDeleting(true)} type="button" variant="destructive">Delete account</Button>
        </SettingsRow>
      </div>

      <p className="settings-policies">
        <a href="/terms" rel="noreferrer" target="_blank">Terms of Service</a>
        <a href="/privacy" rel="noreferrer" target="_blank">Privacy Policy</a>
      </p>

      {changingPassword && (
        <ChangePasswordDialog
          onChanged={() => {
            setChangingPassword(false);
            setPasswordChanged(true);
            setSecurityChanges((count) => count + 1);
          }}
          onClose={() => setChangingPassword(false)}
        />
      )}
      {deleting && <DeleteAccountDialog onClose={() => setDeleting(false)} onDeleted={onAccountDeleted} />}
    </div>
  );
}

function SettingsRow({ id, title, description, children }: {
  id: string;
  title: string;
  description: string;
  children: ReactNode;
}) {
  return (
    <section aria-labelledby={`settings-${id}-title`} className="settings-row">
      <div className="settings-row-text">
        <h2 id={`settings-${id}-title`}>{title}</h2>
        <p>{description}</p>
      </div>
      <div className="settings-row-control">{children}</div>
    </section>
  );
}

function CountryForm({ countryCode, onSaved }: { countryCode: string; onSaved: () => Promise<void> }) {
  const [code, setCode] = useState(countryCode);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setSaving(true);
    setError("");
    setNotice("");
    try {
      await saveCountryOfResidence(code);
      await onSaved();
      setNotice("Country updated.");
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : "Could not save your country. Try again.");
    } finally {
      setSaving(false);
    }
  }

  return (
    <form className="country-settings" onSubmit={(event) => void save(event)}>
      <CountrySelect
        disabled={saving}
        id="settings-country"
        onChange={(next) => {
          setCode(next);
          setNotice("");
        }}
        value={code}
      />
      {error && <p className="form-error-message" role="alert">{error}</p>}
      {notice && <p className="settings-notice" role="status">{notice}</p>}
      {code !== countryCode && (
        <Button disabled={saving || !code} type="submit" variant="primary">{saving ? "Saving…" : "Save country"}</Button>
      )}
    </form>
  );
}
