import type { ReactNode } from "react";
import type { FinancialAccount } from "../api/accountApi";
import { accountIcons, accountStatusLabels, accountTypeLabels } from "../utils/accountLabels";
import { useHiddenBalance } from "../utils/hiddenBalances";
import { formatMoney } from "../utils/money";
import { Icon } from "./Icon";

/**
 * What an authorised provider reported about an account. Nothing supplies this yet, so every card
 * is currently a manual one. The ledger balance always comes from the account itself.
 */
export interface AccountConnection {
  status: "CONNECTED" | "SYNC_FAILED" | "EXPIRED" | "DISCONNECTED";
  /** The holder's name as the provider reports it. */
  holderName: string;
  /** ISO 8601 with a time zone, or null when no synchronisation has succeeded. */
  lastSyncedAt: string | null;
  availableBalance: string | null;
  pendingAmount: string | null;
}

interface AccountCardProps {
  account: FinancialAccount;
  connection?: AccountConnection;
  /** The signed-in user's name, shown on accounts they manage themselves. */
  holderName: string;
  children?: ReactNode;
}

const staleAfterHours = 24;

const connectionLabels: Record<AccountConnection["status"], string> = {
  CONNECTED: "Connected",
  SYNC_FAILED: "Update failed",
  EXPIRED: "Permission expired",
  DISCONNECTED: "Disconnected",
};

export function maskedNumber(account: FinancialAccount): string | null {
  return account.accountNumberLast4 && `•••• ${account.accountNumberLast4}`;
}

export function changedOn(value: string): string {
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? value
    : date.toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric" });
}

function syncedAt(value: string): string {
  return new Date(value).toLocaleString("en-GB", { dateStyle: "medium", timeStyle: "short" });
}

/** Says how old the figures are, and never lets an old or interrupted one pass for current. */
function freshness(account: FinancialAccount, connection?: AccountConnection): { text: string; warning: boolean } {
  if (!connection) return { text: `Last changed ${changedOn(account.updatedAt)}`, warning: false };
  if (!connection.lastSyncedAt) return { text: "Never updated by the provider", warning: true };
  const ageHours = (Date.now() - new Date(connection.lastSyncedAt).getTime()) / 3_600_000;
  if (connection.status !== "CONNECTED") {
    return { text: `Last updated ${syncedAt(connection.lastSyncedAt)}. No longer updating.`, warning: true };
  }
  return ageHours > staleAfterHours
    ? { text: `Last updated ${syncedAt(connection.lastSyncedAt)}. May be out of date.`, warning: true }
    : { text: `Updated ${syncedAt(connection.lastSyncedAt)}`, warning: false };
}

function balanceLabel(account: FinancialAccount, connection?: AccountConnection): string {
  if (connection && connection.status !== "CONNECTED") return "Last known balance";
  if (connection?.availableBalance) return "Available balance";
  return account.accountClass === "LIABILITY" ? "Balance owed" : "Current balance";
}

/** The picture of a card. It holds only phrasing content, so it can also sit inside a button. */
export function AccountCardFace({
  account,
  balanceAction,
  connection,
  heading = false,
  hidden,
  holderName,
}: Omit<AccountCardProps, "children"> & { balanceAction?: ReactNode; heading?: boolean; hidden: boolean }) {
  const Name = heading ? "h3" : "span";
  const number = maskedNumber(account);
  const { text, warning } = freshness(account, connection);
  const money = (amount: string) => hidden ? <Covered /> : formatMoney(amount, account.currency);

  return (
    <span className="money-card-face">
      <span className="money-card-top">
        <span aria-hidden="true" className="money-card-icon"><Icon name={accountIcons[account.type]} size={18} /></span>
        <span className="money-card-institution">{account.providerName || accountTypeLabels[account.type]}</span>
        <span className={`money-card-source${connection ? " money-card-source-connected" : ""}`}>
          {connection ? connectionLabels[connection.status] : "Added by you"}
        </span>
      </span>
      <span className="money-card-identity">
        <Name className="money-card-name">{account.name}</Name>
        {number && (
          <span aria-label={`Account number ending ${account.accountNumberLast4}`} className="money-card-number" role="img">
            {number}
          </span>
        )}
      </span>
      <span className="money-card-balance-block">
        <span className="money-card-label">{balanceLabel(account, connection)}</span>
        <span className="money-card-balance-row">
          <span className="money-card-balance">{money(connection?.availableBalance ?? account.currentBalance)}</span>
          {balanceAction}
        </span>
        {connection?.availableBalance && (
          <span className="money-card-extra">Ledger balance {money(account.currentBalance)}</span>
        )}
        {connection?.pendingAmount && (
          <span className="money-card-extra">Pending {money(connection.pendingAmount)}</span>
        )}
      </span>
      <span className="money-card-facts">
        <span><span className="money-card-label">Holder</span><span>{connection?.holderName ?? holderName}</span></span>
        <span><span className="money-card-label">Type</span><span>{accountTypeLabels[account.type]}</span></span>
        <span><span className="money-card-label">Status</span><span>{accountStatusLabels[account.status]}</span></span>
      </span>
      <span className={`money-card-freshness${warning ? " money-card-warning" : ""}`}>{text}</span>
    </span>
  );
}

export function Covered() {
  return <><span aria-hidden="true">••••••</span><span className="sr-only">Balance hidden</span></>;
}

export function BalanceToggle({ account, hidden, onToggle }: {
  account: FinancialAccount;
  hidden: boolean;
  onToggle: () => void;
}) {
  return (
    <button
      aria-label={`${hidden ? "Show" : "Hide"} balance of ${account.name}`}
      className="money-card-eye"
      onClick={onToggle}
      type="button"
    >
      <Icon name={hidden ? "eye-off" : "eye"} size={18} />
    </button>
  );
}

export function AccountCard({ account, connection, holderName, children }: AccountCardProps) {
  const [hidden, toggle] = useHiddenBalance(account.id);
  return (
    <article className="money-card surface-card">
      <AccountCardFace
        account={account}
        balanceAction={<BalanceToggle account={account} hidden={hidden} onToggle={toggle} />}
        connection={connection}
        heading
        hidden={hidden}
        holderName={holderName}
      />
      {children && <div className="money-card-controls">{children}</div>}
    </article>
  );
}
