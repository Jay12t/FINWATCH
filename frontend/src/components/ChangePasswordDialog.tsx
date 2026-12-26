import { useState } from "react";
import { changePassword } from "../api/authApi";
import { withinPasswordByteLimit } from "../utils/money";
import { FormDialog } from "./FormDialog";
import { TextField } from "./TextField";

export function ChangePasswordDialog({ onClose, onChanged }: { onClose: () => void; onChanged: () => void }) {
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [repeated, setRepeated] = useState("");

  return (
    <FormDialog
      eyebrow="SECURITY"
      onClose={onClose}
      onSubmit={async () => {
        await changePassword(current, next);
        onChanged();
      }}
      submitLabel="Change password"
      title="Change your password"
      validate={() => {
        if (!current) return "Enter your current password.";
        if (next.length < 12) return "Use at least 12 characters for the new password.";
        if (!withinPasswordByteLimit(next)) return "The new password is too long.";
        if (next === current) return "Choose a password that is different from the current one.";
        return next === repeated ? null : "The new passwords do not match.";
      }}
    >
      <div className="transaction-form-wide">
        <TextField
          autoComplete="current-password"
          id="current-password"
          label="Current password"
          onChange={(event) => setCurrent(event.target.value)}
          type="password"
          value={current}
        />
      </div>
      <div className="transaction-form-wide">
        <TextField
          autoComplete="new-password"
          hint="At least 12 characters. Your other devices will be signed out."
          id="new-password"
          label="New password"
          onChange={(event) => setNext(event.target.value)}
          type="password"
          value={next}
        />
      </div>
      <div className="transaction-form-wide">
        <TextField
          autoComplete="new-password"
          id="repeat-password"
          label="Repeat the new password"
          onChange={(event) => setRepeated(event.target.value)}
          type="password"
          value={repeated}
        />
      </div>
    </FormDialog>
  );
}
