// The flip interaction is from Uiverse.io by Praashoo7 - https://uiverse.io/Praashoo7/black-lizard-62
// MIT License, Copyright (c) Praashoo7 (Prashant)
import { useEffect, useState } from "react";
import type { FinancialAccount } from "../api/accountApi";
import { accountStatusLabels, accountTypeLabels } from "../utils/accountLabels";
import { useHiddenBalance } from "../utils/hiddenBalances";
import { AccountCardFace, connectionLabels, maskedNumber, type AccountConnection } from "./AccountCard";
import { Button } from "./Button";
import { Icon } from "./Icon";

interface AccountDetailsCardProps {
  account: FinancialAccount;
  connection?: AccountConnection;
  holderName: string;
  onClose: () => void;
  onOpenTransactions: () => void;
}

export function AccountDetailsCard({ account, connection, holderName, onClose, onOpenTransactions }: AccountDetailsCardProps) {
  const [flipped, setFlipped] = useState(false);
  const [hidden, toggleHidden] = useHiddenBalance(account.id);

  useEffect(() => {
    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === "Escape") onClose();
    }
    window.addEventListener("keydown", closeOnEscape);
    return () => window.removeEventListener("keydown", closeOnEscape);
  }, [onClose]);

  const facts = [
    ["Managed by", connection ? `Connection · ${connectionLabels[connection.status]}` : "You, entered by hand"],
    ["Institution", account.providerName || "Not specified"],
    ["Account number", maskedNumber(account) ?? "Not added"],
    ["Account type", accountTypeLabels[account.type]],
    ["Classification", account.accountClass === "ASSET" ? "Asset" : "Liability"],
    ["Currency", account.currency],
    ["Status", accountStatusLabels[account.status]],
    ["Tracking", account.includeInTracking ? "Included" : "Excluded"],
    ["Created", formatDate(account.createdAt)],
  ];

  return (
    <div
      className="account-details-backdrop"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) onClose();
      }}
    >
      <section
        aria-labelledby="account-details-title"
        aria-modal="true"
        className="account-details-dialog surface-card"
        role="dialog"
      >
        <div className="account-details-heading">
          <div>
            <p className="page-eyebrow">ACCOUNT DETAILS</p>
            <h2 id="account-details-title">{account.name}</h2>
          </div>
          <Button aria-label="Close account details" onClick={onClose} type="button" variant="quiet">
            <Icon name="x" size={20} />
          </Button>
        </div>
        <button
          aria-label={flipped ? "Show account balance side" : "Show account details side"}
          aria-pressed={flipped}
          className="account-flip-card"
          onClick={() => setFlipped((value) => !value)}
          type="button"
        >
          <span className="account-flip-inner">
            <span aria-hidden={flipped} className="account-flip-front">
              <AccountCardFace account={account} connection={connection} hidden={hidden} holderName={holderName} />
            </span>
            <span aria-hidden={!flipped} className="account-flip-back">
              <span className="account-flip-back-heading">ACCOUNT INFORMATION</span>
              {facts.map(([label, value]) => (
                <span className="account-flip-detail-row" key={label}><span>{label}</span><strong>{value}</strong></span>
              ))}
            </span>
          </span>
        </button>
        <p className="account-flip-hint">Select the card to flip between balance and account information.</p>
        <div className="account-details-actions">
          <Button onClick={toggleHidden} type="button" variant="secondary">
            {hidden ? "Show balance" : "Hide balance"}
          </Button>
          <Button onClick={onOpenTransactions} type="button" variant="secondary">View transactions</Button>
          <Button onClick={onClose} type="button" variant="primary">Done</Button>
        </div>
      </section>
    </div>
  );
}

function formatDate(value: string): string {
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? value
    : new Intl.DateTimeFormat(undefined, { dateStyle: "medium" }).format(date);
}
