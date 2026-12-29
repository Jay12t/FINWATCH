import { useEffect, useRef, useState } from "react";
import type { FinancialAccount } from "../api/accountApi";
import {
  chooseAccounts,
  disconnect,
  finishConnection,
  updateConnection,
  type Approval,
  type Connection,
  type LinkedAccount,
  type Reconciliation,
} from "../api/connectionApi";
import { formatDate } from "../utils/dates";
import { formatMoney, isZeroMoney } from "../utils/money";
import { Button } from "./Button";
import { ChooseAccountsDialog } from "./ChooseAccountsDialog";
import { FactList } from "./FactList";
import { Loading } from "./Loading";

const updateAfterHours = 6;

const problems: Record<string, string> = {
  AUTHORIZATION_ENDED: "The permission has ended.",
  RATE_LIMITED: "It asked us to wait. Try again later.",
  UNAVAILABLE: "It is not answering. Try again later.",
  REFUSED: "It refused the request.",
  UNUSABLE_ANSWER: "It sent something FINWATCH cannot read, so nothing was changed.",
  UNEXPECTED: "The update stopped, so nothing was changed.",
};

const agreements: Record<Reconciliation, [label: string, explanation: string]> = {
  AGREES: ["Balances agree", ""],
  WAITING: ["Waiting", "The difference is the payments that wait, either for you or for the bank to finish them."],
  DIFFERENT: ["Balances differ", "Something may be missing or typed twice. FINWATCH never changes your balance to hide this."],
  UNKNOWN: ["Not compared", "There is no balance from the last 3 days to compare with."],
};

interface ConnectionsPanelProps {
  connections: Connection[];
  accounts: FinancialAccount[];
  /** How many payments wait for a decision. */
  reviews: number;
  onOpenReview: () => void;
  /** What the institution sent back, when the person has just returned from it. */
  approval: Approval | null;
  onApprovalUsed: () => void;
  /** The balances and transactions may have changed. */
  onChanged: () => Promise<void>;
  onReconnect: (connection: Connection) => void;
}

export function ConnectionsPanel({
  connections, accounts, reviews, approval, onOpenReview, onApprovalUsed, onChanged, onReconnect,
}: ConnectionsPanelProps) {
  const [busy, setBusy] = useState("");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [choosing, setChoosing] = useState("");
  const used = useRef("");
  const refreshed = useRef(new Set<string>());

  async function run(id: string, action: () => Promise<unknown>, done = "") {
    setBusy(id);
    setError("");
    setNotice("");
    try {
      await action();
      setNotice(done);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "This could not be completed. Try again.");
    } finally {
      await onChanged();
      setBusy("");
    }
  }

  useEffect(() => {
    // An approval works once, so a second run of this effect must not send it again.
    if (!approval || used.current === approval.state) return;
    used.current = approval.state;
    onApprovalUsed();
    void run("approval", async () => setChoosing((await finishConnection(approval)).id), "Connected.");
  });

  useEffect(() => {
    const due = connections.find((connection) => connection.status === "ACTIVE"
      && !refreshed.current.has(connection.id)
      && connection.accounts.some((account) => account.chosen)
      && (connection.updateWaiting || !connection.lastSyncedAt
        || Date.now() - new Date(connection.lastSyncedAt).getTime() > updateAfterHours * 3_600_000));
    if (!due || busy) return;
    refreshed.current.add(due.id);
    void run(due.id, () => updateConnection(due.id));
  });

  const open = connections.find((connection) => connection.id === choosing && connection.status === "ACTIVE");

  if (connections.length === 0 && !busy && !error && !notice) return null;

  return (
    <section aria-labelledby="connections-heading" className="connections surface-card">
      <h2 id="connections-heading">Connected institutions</h2>
      {busy === "approval" && <Loading label="Finishing the connection…" />}
      {error && <p className="accounts-message accounts-error" role="alert">{error}</p>}
      {notice && <p className="accounts-message accounts-success" role="status">{notice}</p>}
      {reviews > 0 && (
        <div className="connection-review">
          <p><strong>{reviews === 1 ? "1 payment needs" : `${reviews} payments need`} your answer.</strong> Until then FINWATCH does not add {reviews === 1 ? "it" : "them"} or change your records.</p>
          <Button onClick={onOpenReview} type="button" variant="primary">Review</Button>
        </div>
      )}
      <ul>
        {connections.map((connection) => (
          <ConnectionItem
            busy={busy !== ""}
            connection={connection}
            key={connection.id}
            onChoose={() => setChoosing(connection.id)}
            onDisconnect={() => {
              if (window.confirm(`Disconnect ${connection.institutionName}? FINWATCH stops reading it at once and deletes its access. What is already in your records stays.`)) {
                void run(connection.id, () => disconnect(connection.id), `${connection.institutionName} is disconnected.`);
              }
            }}
            onReconnect={() => onReconnect(connection)}
            onUpdate={() => void run(connection.id, () => updateConnection(connection.id))}
            updating={busy === connection.id}
          />
        ))}
      </ul>
      {open && busy === "" && (
        <ChooseAccountsDialog
          accounts={accounts}
          connection={open}
          followed={new Set(connections.flatMap((connection) => connection.accounts
            .flatMap((account) => account.financialAccountId ?? [])))}
          onClose={() => setChoosing("")}
          onSave={async (ids, joinTo) => {
            await chooseAccounts(open.id, ids, joinTo);
            setChoosing("");
            setNotice("Your choice was saved.");
            await onChanged();
          }}
        />
      )}
    </section>
  );
}

function ConnectionItem({ connection, busy, updating, onChoose, onUpdate, onReconnect, onDisconnect }: {
  connection: Connection;
  busy: boolean;
  updating: boolean;
  onChoose: () => void;
  onUpdate: () => void;
  onReconnect: () => void;
  onDisconnect: () => void;
}) {
  const followed = connection.accounts.filter((account) => account.chosen);
  const ended = connection.status !== "ACTIVE";

  return (
    <li>
      <div className="connection-heading">
        <h3>{connection.institutionName}</h3>
        <span className={`connect-status${ended ? "" : " connect-status-ready"}`}>
          {ended ? "Permission ended" : "Connected"}
        </span>
      </div>
      <p className="accounts-description">
        {connection.lastSyncedAt
          ? `Last updated ${new Date(connection.lastSyncedAt).toLocaleString("en-GB", { dateStyle: "medium", timeStyle: "short" })}`
          : "Not updated yet"}
        {!ended && ` · Permission until ${formatDate(connection.permissionEndsAt.slice(0, 10))}`}
      </p>
      {connection.lastError && !ended && (
        <p className="connection-problem">Last try: {problems[connection.lastError] ?? problems.UNEXPECTED}</p>
      )}
      {followed.map((account) => (
        <FollowedAccount account={account} institutionName={connection.institutionName} key={account.id} />
      ))}
      {!ended && followed.length === 0 && (
        <p className="accounts-description">
          {connection.accounts.length === 0
            ? "It reported no account that FINWATCH can follow."
            : "No account is followed yet, so nothing is read."}
        </p>
      )}
      <div className="connection-actions">
        {ended ? <Button disabled={busy} onClick={onReconnect} type="button" variant="primary">Approve again</Button>
          : (
            <>
              {connection.accounts.length > 0 && (
                <Button disabled={busy} onClick={onChoose} type="button" variant={followed.length === 0 ? "primary" : "secondary"}>
                  Choose accounts
                </Button>
              )}
              <Button disabled={busy} onClick={onUpdate} type="button" variant="secondary">
                {updating ? "Updating…" : "Update now"}
              </Button>
            </>
          )}
        <Button className="button-remove" disabled={busy} onClick={onDisconnect} type="button" variant="quiet">
          Disconnect
        </Button>
      </div>
    </li>
  );
}

function FollowedAccount({ account, institutionName }: { account: LinkedAccount; institutionName: string }) {
  const money = (amount: string) => formatMoney(amount, account.currency);
  const [label, explanation] = agreements[account.reconciliation ?? "UNKNOWN"];
  const facts: [string, string][] = [];
  if (account.reportedBalance) facts.push([`${institutionName} says`, money(account.reportedBalance)]);
  if (account.finwatchBalance) facts.push(["FINWATCH says", money(account.finwatchBalance)]);
  if (account.setAside && !isZeroMoney(account.setAside)) facts.push(["Set aside in savings goals", money(account.setAside)]);
  if (account.difference && !isZeroMoney(account.difference)) facts.push(["Difference", money(account.difference)]);
  return (
    <div className="followed-account">
      <div className="connection-heading">
        <strong>{account.name}</strong>
        {account.accountNumberLast4 && <span className="accounts-description">•••• {account.accountNumberLast4}</span>}
        {account.reconciliation && (
          <span className={`connect-status${account.reconciliation === "DIFFERENT" ? " connect-status-differs" : ""}`}>{label}</span>
        )}
      </div>
      {facts.length > 0 && <FactList facts={facts} />}
      {account.reconciliation && explanation && <p className="connect-note">{explanation}</p>}
    </div>
  );
}
