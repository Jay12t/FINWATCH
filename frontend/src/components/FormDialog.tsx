import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { Button } from "./Button";
import { FormPageClose } from "./FormPageClose";
import { Icon } from "./Icon";

interface FormDialogProps {
  eyebrow: string;
  title: string;
  submitLabel: string;
  /** Marks an action that cannot be undone. */
  destructive?: boolean;
  /** Fills the phone's screen, for a form too long for a small sheet. */
  page?: boolean;
  children: ReactNode;
  onClose: () => void;
  /** Replaces Cancel with a way back to an earlier step. */
  onBack?: () => void;
  /** Returns a message when the entries are invalid, otherwise null. */
  validate: () => string | null;
  onSubmit: () => Promise<void>;
}

/** A modal form that reports errors in place and cannot be closed or resubmitted while saving. */
export function FormDialog({
  eyebrow, title, submitLabel, destructive = false, page = false, children, onClose, onBack, validate, onSubmit,
}: FormDialogProps) {
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === "Escape" && !busy) onClose();
    }
    window.addEventListener("keydown", closeOnEscape);
    return () => window.removeEventListener("keydown", closeOnEscape);
  }, [busy, onClose]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    const problem = validate();
    setError(problem ?? "");
    if (problem) return;
    setBusy(true);
    try {
      await onSubmit();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "FINWATCH could not save this. Try again.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className={`account-form-backdrop${page ? " form-page" : ""}`} onMouseDown={(event) => {
      if (event.target === event.currentTarget && !busy) onClose();
    }}>
      <section
        aria-labelledby="form-dialog-title"
        aria-modal="true"
        className="account-form-dialog surface-card"
        role="dialog"
      >
        <div className="account-form-heading">
          <div>
            <p className="page-eyebrow">{eyebrow}</p>
            <h2 id="form-dialog-title">{title}</h2>
          </div>
          {page ? (
            <FormPageClose busy={busy} label="Close form" onClose={onBack ?? onClose} />
          ) : (
            <Button aria-label="Close form" disabled={busy} onClick={onClose} type="button" variant="quiet">
              <Icon name="x" size={20} />
            </Button>
          )}
        </div>
        <form className="transaction-form" noValidate onSubmit={(event) => void submit(event)}>
          {children}
          {error && <p className="form-error-message transaction-form-wide" role="alert">{error}</p>}
          <div className="account-form-actions">
            <Button disabled={busy} onClick={onBack ?? onClose} type="button" variant="secondary">
              {onBack ? "Back" : "Cancel"}
            </Button>
            <Button disabled={busy} type="submit" variant={destructive ? "destructive" : "animated"}>
              {busy ? (destructive ? "Deleting…" : "Saving…") : submitLabel}
            </Button>
          </div>
        </form>
      </section>
    </div>
  );
}
