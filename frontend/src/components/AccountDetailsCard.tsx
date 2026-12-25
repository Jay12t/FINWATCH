// From Uiverse.io by Praashoo7 - https://uiverse.io/Praashoo7/black-lizard-62
// MIT License, Copyright (c) Praashoo7 (Prashant)
import { useEffect, useState } from "react";
import type { FinancialAccount } from "../api/accountApi";
import { formatMoney } from "../utils/money";
import { Button } from "./Button";
import { Icon } from "./Icon";

interface AccountDetailsCardProps {
  account: FinancialAccount;
  onClose: () => void;
}

export function AccountDetailsCard({ account, onClose }: AccountDetailsCardProps) {
  const [flipped, setFlipped] = useState(false);

  useEffect(() => {
    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === "Escape") onClose();
    }
    window.addEventListener("keydown", closeOnEscape);
    return () => window.removeEventListener("keydown", closeOnEscape);
  }, [onClose]);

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
              <span className="account-flip-brand">
                <span aria-hidden="true" className="account-flip-mark"><span /></span>
                <span>FINWATCH</span>
                <span className="account-flip-kind">FINANCIAL ACCOUNT</span>
              </span>
              <span className="account-flip-account-name">{account.name}</span>
              <span className="account-flip-balance">{formatMoney(account.currentBalance, account.currency)}</span>
              <span className="account-flip-caption">
                {accountTypeLabel(account.type)}{account.providerName ? ` · ${account.providerName}` : ""}
              </span>
              <span className="account-flip-footer">
                <span>{account.currency}</span>
                <span>{statusLabel(account.status)}</span>
              </span>
            </span>
            <span aria-hidden={!flipped} className="account-flip-back">
              <span className="account-flip-back-heading">ACCOUNT INFORMATION</span>
              <span className="account-flip-detail-row">
                <span>Classification</span><strong>{account.accountClass === "ASSET" ? "Asset" : "Liability"}</strong>
              </span>
              <span className="account-flip-detail-row">
                <span>Account type</span><strong>{accountTypeLabel(account.type)}</strong>
              </span>
              <span className="account-flip-detail-row">
                <span>Provider</span><strong>{account.providerName || "Not specified"}</strong>
              </span>
              <span className="account-flip-detail-row">
                <span>Tracking</span><strong>{account.includeInTracking ? "Included" : "Excluded"}</strong>
              </span>
              <span className="account-flip-detail-row">
                <span>Created</span><strong>{formatDate(account.createdAt)}</strong>
              </span>
              <span className="account-flip-footer">
                <span>{account.currency}</span>
                <span>{statusLabel(account.status)}</span>
              </span>
            </span>
          </span>
        </button>
        <p className="account-flip-hint">Select the card to flip between balance and account information.</p>
        <div className="account-details-actions">
          <Button onClick={onClose} type="button" variant="secondary">Done</Button>
        </div>
      </section>
    </div>
  );
}

function accountTypeLabel(type: FinancialAccount["type"]): string {
  switch (type) {
    case "BANK":
      return "Bank account";
    case "MOBILE_MONEY":
      return "Mobile money";
    case "CASH_WALLET":
      return "Cash wallet";
    case "SAVINGS":
      return "Savings account";
    case "INVESTMENT":
      return "Investment account";
    case "CRYPTOCURRENCY":
      return "Cryptocurrency account";
  }
}

function statusLabel(status: FinancialAccount["status"]): string {
  switch (status) {
    case "ACTIVE":
      return "Active";
    case "INACTIVE":
      return "Inactive";
    case "ARCHIVED":
      return "Archived";
  }
}

function formatDate(value: string): string {
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? value
    : new Intl.DateTimeFormat(undefined, { dateStyle: "medium" }).format(date);
}
