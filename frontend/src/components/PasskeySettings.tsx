import { useCallback, useEffect, useState } from "react";
import { addPasskey, listPasskeys, passkeysSupported, removePasskey, type Passkey } from "../api/passkeyApi";
import { Button } from "./Button";
import { FormDialog } from "./FormDialog";
import { Icon } from "./Icon";
import { TextField } from "./TextField";

function messageFrom(error: unknown): string {
  return error instanceof Error ? error.message : "FINWATCH could not complete the request. Try again.";
}

function day(instant: string): string {
  return new Date(instant).toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric" });
}

function thisDevice(): string {
  const agent = navigator.userAgent;
  if (/iPhone/.test(agent)) return "iPhone";
  if (/iPad/.test(agent)) return "iPad";
  if (/Android/.test(agent)) return "Android phone";
  if (/Windows/.test(agent)) return "Windows computer";
  return /Mac/.test(agent) ? "Mac" : "This device";
}

export function PasskeySettings({ onChanged }: { onChanged: () => void }) {
  const [passkeys, setPasskeys] = useState<Passkey[] | null>(null);
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState("");
  const [notice, setNotice] = useState("");
  const [error, setError] = useState("");
  const supported = passkeysSupported();

  const load = useCallback(async () => {
    try {
      setPasskeys(await listPasskeys());
    } catch (failure) {
      setError(messageFrom(failure));
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function remove(passkey: Passkey) {
    if (!window.confirm(`Remove “${passkey.name}”? It will stop working, and your other devices will be signed out.`)) {
      return;
    }
    setNotice("");
    setError("");
    setRemoving(passkey.id);
    try {
      await removePasskey(passkey.id);
      setNotice(`${passkey.name} removed. Your device may still list it; you can delete it there too.`);
      onChanged();
      await load();
    } catch (failure) {
      setError(messageFrom(failure));
    } finally {
      setRemoving("");
    }
  }

  return (
    <div className="settings-security">
      {passkeys && passkeys.length > 0 && (
        <ul aria-label="Your passkeys" className="passkey-list">
          {passkeys.map((passkey) => (
            <li key={passkey.id}>
              <span className="passkey-icon"><Icon name="key" size={17} /></span>
              <div>
                <strong>{passkey.name}</strong>
                <small>
                  Added {day(passkey.createdAt)}
                  {" · "}
                  {passkey.lastUsedAt ? `last used ${day(passkey.lastUsedAt)}` : "not used yet"}
                </small>
              </div>
              <Button
                aria-label={`Remove ${passkey.name}`}
                disabled={removing !== ""}
                onClick={() => void remove(passkey)}
                type="button"
                variant="quiet"
              >
                {removing === passkey.id ? "Removing…" : "Remove"}
              </Button>
            </li>
          ))}
        </ul>
      )}
      {supported ? (
        <Button
          disabled={passkeys === null}
          onClick={() => {
            setNotice("");
            setError("");
            setAdding(true);
          }}
          type="button"
          variant="secondary"
        >
          Add a passkey
        </Button>
      ) : (
        <p className="field-hint">This browser cannot use passkeys at this address. They need a secure (https) address.</p>
      )}
      {error && <p className="form-error-message" role="alert">{error}</p>}
      {notice && <p className="settings-notice" role="status">{notice}</p>}
      {adding && (
        <AddPasskeyDialog
          onAdded={(name) => {
            setAdding(false);
            setNotice(`${name} can now sign you in.`);
            onChanged();
            void load();
          }}
          onClose={() => setAdding(false)}
        />
      )}
    </div>
  );
}

function AddPasskeyDialog({ onAdded, onClose }: { onAdded: (name: string) => void; onClose: () => void }) {
  const [name, setName] = useState(thisDevice);
  const [password, setPassword] = useState("");

  return (
    <FormDialog
      eyebrow="SECURITY"
      onClose={onClose}
      onSubmit={async () => {
        await addPasskey(name.trim(), password);
        onAdded(name.trim());
      }}
      submitLabel="Continue"
      title="Add a passkey"
      validate={() => {
        if (!name.trim()) return "Give this passkey a name.";
        return password ? null : "Enter your current password.";
      }}
    >
      <div className="transaction-form-wide">
        <TextField
          hint="So you can tell your devices apart."
          id="passkey-name"
          label="Name"
          maxLength={60}
          onChange={(event) => setName(event.target.value)}
          value={name}
        />
      </div>
      <div className="transaction-form-wide">
        <TextField
          autoComplete="current-password"
          hint="Next, your device asks for your face, fingerprint or PIN. FINWATCH never receives them."
          id="passkey-password"
          label="Current password"
          onChange={(event) => setPassword(event.target.value)}
          type="password"
          value={password}
        />
      </div>
    </FormDialog>
  );
}
