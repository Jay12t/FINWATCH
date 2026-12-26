import { useEffect, useState } from "react";
import { listSignIns, type SignInAction, type SignInEntry } from "../api/signInApi";
import { Button } from "./Button";
import { Icon } from "./Icon";

const SHORT = 5;

const titles: Record<SignInAction, string> = {
  SIGNED_IN: "Signed in",
  SIGNED_IN_WITH_PASSKEY: "Signed in with a passkey",
  SIGN_IN_FAILED: "Wrong password",
  PASSWORD_CHANGED: "Password changed",
  PASSWORD_RESET: "Password reset by email",
  PASSKEY_ADDED: "Passkey added",
  PASSKEY_REMOVED: "Passkey removed",
};

function iconFor(action: SignInAction) {
  if (action === "SIGN_IN_FAILED") return "x";
  return action === "SIGNED_IN" ? "shield" : "key";
}

function when(instant: string): string {
  return new Date(instant).toLocaleString("en-GB", {
    day: "numeric", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit",
  });
}

export function SignInHistory() {
  const [entries, setEntries] = useState<SignInEntry[] | null>(null);
  const [showAll, setShowAll] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    let open = true;
    listSignIns().then(
      (loaded) => {
        if (open) setEntries(loaded);
      },
      () => {
        if (open) setError("Your sign-in history could not be loaded. Try again later.");
      },
    );
    return () => {
      open = false;
    };
  }, []);

  if (error) return <p className="form-error-message" role="alert">{error}</p>;
  if (!entries) return null;

  return (
    <div className="settings-security">
      {entries.length === 0 ? (
        <p className="field-hint">Nothing yet. Your next sign-in will appear here.</p>
      ) : (
        <ul aria-label="Your sign-ins" className="passkey-list">
          {(showAll ? entries : entries.slice(0, SHORT)).map((entry) => (
            <li key={`${entry.at}-${entry.action}-${entry.device}`}>
              <span className={entry.action === "SIGN_IN_FAILED" ? "passkey-icon sign-in-failed" : "passkey-icon"}>
                <Icon name={iconFor(entry.action)} size={17} />
              </span>
              <div>
                <strong>
                  {titles[entry.action]}
                  {entry.count > 1 && `, ${entry.count} times`}
                </strong>
                <small>{entry.device ? `${entry.device} · ` : ""}{when(entry.at)}</small>
              </div>
              {entry.current && <span className="account-status account-status-active">This device</span>}
            </li>
          ))}
        </ul>
      )}
      {!showAll && entries.length > SHORT && (
        <Button onClick={() => setShowAll(true)} type="button" variant="quiet">Show all {entries.length}</Button>
      )}
      <p className="field-hint">
        Something that was not you? Change your password, which signs out your other devices, and remove any
        passkey you did not add.
      </p>
    </div>
  );
}
