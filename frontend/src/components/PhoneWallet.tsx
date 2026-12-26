import { useEffect, useRef, useState, type ReactNode } from "react";
import type { FinancialAccount } from "../api/accountApi";
import { accountIcons, accountStatusLabels, accountTypeLabels } from "../utils/accountLabels";
import { useHiddenBalance } from "../utils/hiddenBalances";
import { formatMoney } from "../utils/money";
import {
  BalanceToggle, changedOn, connectionLabels, Covered, maskedNumber, type AccountConnection,
} from "./AccountCard";
import { Icon } from "./Icon";

/** Accounts stacked like cards in a wallet. Tapping one slides it open; only one is open at a time. */
export function PhoneWallet({ accounts, connectionOf, children }: {
  accounts: FinancialAccount[];
  connectionOf: (account: FinancialAccount) => AccountConnection | undefined;
  /** What can be done with an account, shown once its card is open. */
  children: (account: FinancialAccount) => ReactNode;
}) {
  const [openId, setOpenId] = useState(accounts.length === 1 ? accounts[0].id : "");

  return (
    <ul aria-label="Your accounts" className="phone-wallet">
      {accounts.map((account) => (
        <WalletCard
          account={account}
          connection={connectionOf(account)}
          key={account.id}
          onToggle={() => setOpenId(openId === account.id ? "" : account.id)}
          open={openId === account.id}
        >
          {children(account)}
        </WalletCard>
      ))}
    </ul>
  );
}

function WalletCard({ account, connection, open, onToggle, children }: {
  account: FinancialAccount;
  connection?: AccountConnection;
  open: boolean;
  onToggle: () => void;
  children: ReactNode;
}) {
  const card = useRef<HTMLLIElement>(null);
  const wasOpen = useRef(open);
  // Another card closing above can push this one off the screen.
  useEffect(() => {
    if (open && !wasOpen.current) card.current?.scrollIntoView?.({ block: "nearest" });
    wasOpen.current = open;
  }, [open]);
  const [hidden, toggleHidden] = useHiddenBalance(account.id);
  const number = maskedNumber(account);
  const facts = [
    ["Source", connection ? connectionLabels[connection.status] : "Added by you"],
    ...(connection?.availableBalance ? [["Available", hidden ? "Hidden" : formatMoney(connection.availableBalance, account.currency)]] : []),
    ["Type", accountTypeLabels[account.type]],
    ["Class", account.accountClass === "ASSET" ? "Asset" : "Liability"],
    ["Tracking", account.includeInTracking ? "Included in totals" : "Excluded from totals"],
    ["Status", accountStatusLabels[account.status]],
    ["Last changed", changedOn(account.updatedAt)],
  ];

  return (
    <li className={`phone-wallet-card phone-wallet-${account.type.toLowerCase().replace("_", "-")}`} ref={card}>
      <button aria-expanded={open} className="phone-wallet-face" onClick={onToggle} type="button">
        <span aria-hidden="true" className="phone-wallet-icon"><Icon name={accountIcons[account.type]} size={18} /></span>
        <span className="phone-wallet-name">
          <strong>{account.name}</strong>
          <span>{[account.providerName || accountTypeLabels[account.type], number].filter(Boolean).join(" · ")}</span>
        </span>
        <span className="phone-wallet-balance">
          <strong>{hidden ? <Covered /> : formatMoney(account.currentBalance, account.currency)}</strong>
          {account.accountClass === "LIABILITY" && <span>Owed</span>}
          {account.status !== "ACTIVE" && <span>{accountStatusLabels[account.status]}</span>}
        </span>
      </button>
      {open && (
        <div className="phone-wallet-open">
          <dl>
            {facts.map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}
          </dl>
          <div className="phone-wallet-eye">
            <span>{hidden ? "Balance hidden" : "Balance shown"}</span>
            <BalanceToggle account={account} hidden={hidden} onToggle={toggleHidden} />
          </div>
          {children}
        </div>
      )}
    </li>
  );
}
