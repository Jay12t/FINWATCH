import { useState } from "react";
import { deleteAccount, type DeletionReason } from "../api/authApi";
import { FormDialog } from "./FormDialog";
import { TextField } from "./TextField";

const reasons: Record<DeletionReason, string> = {
  NOT_USEFUL: "I don’t find it useful",
  MISSING_FEATURES: "It’s missing features I need",
  HARD_TO_USE: "It’s hard to use",
  PRIVACY: "I’m worried about my privacy",
  USING_ANOTHER_APP: "I’m using another app",
  OTHER: "Something else",
};
const confirmationWord = "DELETE";

/** An optional survey first, then a confirmation that needs the password and a typed word. */
export function DeleteAccountDialog({ onClose, onDeleted }: { onClose: () => void; onDeleted: () => void }) {
  const [confirming, setConfirming] = useState(false);
  const [reason, setReason] = useState<DeletionReason | null>(null);
  const [comment, setComment] = useState("");
  const [password, setPassword] = useState("");
  const [typed, setTyped] = useState("");

  if (!confirming) {
    return (
      <FormDialog
        eyebrow="STEP 1 OF 2"
        key="survey"
        onClose={onClose}
        onSubmit={async () => setConfirming(true)}
        submitLabel={reason ? "Continue" : "Skip and continue"}
        title="Why are you leaving?"
        validate={() => null}
      >
        <fieldset className="survey-options transaction-form-wide">
          <legend className="field-hint">
            Optional. Your answer is saved without your name or email, and helps improve FINWATCH.
          </legend>
          {Object.entries(reasons).map(([value, label]) => (
            <label className="survey-option" key={value}>
              <input
                checked={reason === value}
                name="deletion-reason"
                onChange={() => setReason(value as DeletionReason)}
                type="radio"
              />
              <span>{label}</span>
            </label>
          ))}
        </fieldset>
        {reason && (
          <div className="form-field transaction-form-wide">
            <label className="field-label" htmlFor="deletion-comment">Anything else? (optional)</label>
            <textarea
              className="text-input survey-comment"
              id="deletion-comment"
              maxLength={500}
              onChange={(event) => setComment(event.target.value)}
              placeholder="Please leave out personal or bank details."
              rows={3}
              value={comment}
            />
          </div>
        )}
      </FormDialog>
    );
  }

  return (
    <FormDialog
      destructive
      eyebrow="STEP 2 OF 2"
      key="confirm"
      onClose={onClose}
      onSubmit={async () => {
        await deleteAccount(password, reason, comment.trim());
        onDeleted();
      }}
      submitLabel="Delete forever"
      title="Delete your account?"
      validate={() => {
        if (!password) return "Enter your password.";
        return typed.trim().toUpperCase() === confirmationWord ? null : `Type ${confirmationWord} to confirm.`;
      }}
    >
      <p className="deletion-warning transaction-form-wide">
        This erases your profile, accounts, transactions, categories and savings goals. It cannot be undone, and
        nobody can bring them back for you.
      </p>
      <div className="transaction-form-wide">
        <TextField
          autoComplete="current-password"
          id="deletion-password"
          label="Your password"
          onChange={(event) => setPassword(event.target.value)}
          type="password"
          value={password}
        />
      </div>
      <div className="transaction-form-wide">
        <TextField
          autoComplete="off"
          id="deletion-confirmation"
          label={`Type ${confirmationWord} to confirm`}
          onChange={(event) => setTyped(event.target.value)}
          value={typed}
        />
      </div>
    </FormDialog>
  );
}
