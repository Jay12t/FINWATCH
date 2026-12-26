import { useEffect, useState } from "react";
import { getTransfer, type Transfer } from "../api/transferApi";
import { formatDate } from "../utils/dates";
import { formatMoney } from "../utils/money";
import { Button } from "./Button";
import { FactList } from "./FactList";
import { Icon } from "./Icon";
import { Loading } from "./Loading";

export function TransferDetails({ transferId, onClose }: { transferId: string; onClose: () => void }) {
  const [transfer, setTransfer] = useState<Transfer | null>(null);
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let current = true;
    setError("");
    getTransfer(transferId).then(
      (loaded) => { if (current) setTransfer(loaded); },
      (failure: unknown) => {
        if (current) setError(failure instanceof Error ? failure.message : "This transfer could not be loaded.");
      },
    );
    return () => {
      current = false;
    };
  }, [transferId, attempt]);

  useEffect(() => {
    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === "Escape") onClose();
    }
    window.addEventListener("keydown", closeOnEscape);
    return () => window.removeEventListener("keydown", closeOnEscape);
  }, [onClose]);

  return (
    <div className="account-form-backdrop" onMouseDown={(event) => {
      if (event.target === event.currentTarget) onClose();
    }}>
      <section
        aria-labelledby="transfer-details-title"
        aria-modal="true"
        className="account-form-dialog surface-card"
        role="dialog"
      >
        <div className="account-form-heading">
          <div>
            <p className="page-eyebrow">TRANSFER</p>
            <h2 id="transfer-details-title">Transfer details</h2>
          </div>
          <Button aria-label="Close transfer details" onClick={onClose} type="button" variant="quiet">
            <Icon name="x" size={20} />
          </Button>
        </div>
        {error ? (
          <div className="accounts-load-error" role="alert">
            <p>{error}</p>
            <Button onClick={() => setAttempt(attempt + 1)} variant="secondary">Try again</Button>
          </div>
        ) : !transfer ? (
          <Loading label="Loading this transfer…" />
        ) : (
          <>
            <p className="transfer-amount">{formatMoney(transfer.amount, transfer.currency)}</p>
            <FactList
              facts={[
                ["From", transfer.sourceAccountName],
                ["To", transfer.destinationAccountName],
                ["Date", formatDate(transfer.occurredOn)],
                ["Description", transfer.description],
                ["Reference", transfer.reference ?? "None"],
                ["Transfer ID", transfer.id],
              ]}
            />
          </>
        )}
      </section>
    </div>
  );
}
