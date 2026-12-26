import { useEffect, useRef, useState } from "react";
import {
  chooseAccounts,
  disconnect,
  finishConnection,
  updateConnection,
  type Approval,
  type Connection,
} from "../api/connectionApi";
import { formatDate } from "../utils/dates";
import { formatMoney } from "../utils/money";
import { Button } from "./Button";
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

interface ConnectionsPanelProps {
  connections: Connection[];
  /** What the institution sent back, when the person has just returned from it. */
  approval: Approval | null;
  onApprovalUsed: () => void;
  /** The balances and transactions may have changed. */
  onChanged: () => Promise<void>;
  onReconnect: (institutionCode: string) => void;
}

export function ConnectionsPanel({
  connections, approval, onApprovalUsed, onChanged, onReconnect,
}: ConnectionsPanelProps) {
  const [busy, setBusy] = useState("");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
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
    void run("approval", () => finishConnection(approval), "Connected. Choose the accounts to follow.");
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

  if (connections.length === 0 && !busy && !error && !notice) return null;

  return (
    <section aria-labelledby="connections-heading" className="connections surface-card">
      <h2 id="connections-heading">Connected institutions</h2>
      {busy === "approval" && <Loading label="Finishing the connection…" />}
      {error && <p className="accounts-message accounts-error" role="alert">{error}</p>}
      {notice && <p className="accounts-message accounts-success" role="status">{notice}</p>}
      <ul>
        {connections.map((connection) => (
          <ConnectionItem
            busy={busy !== ""}
            connection={connection}
            key={`${connection.id}:${connection.accounts.length}`}
            onChoose={(ids) => void run(connection.id, () => chooseAccounts(connection.id, ids), "Your choice was saved.")}
            onDisconnect={() => {
              if (window.confirm(`Disconnect ${connection.institutionName}? FINWATCH stops reading it at once and deletes its access. What is already in your records stays.`)) {
                void run(connection.id, () => disconnect(connection.id), `${connection.institutionName} is disconnected.`);
              }
            }}
            onReconnect={() => onReconnect(connection.institutionCode)}
            onUpdate={() => void run(connection.id, () => updateConnection(connection.id))}
            updating={busy === connection.id}
          />
        ))}
      </ul>
    </section>
  );
}

function ConnectionItem({ connection, busy, updating, onChoose, onUpdate, onReconnect, onDisconnect }: {
  connection: Connection;
  busy: boolean;
  updating: boolean;
  onChoose: (ids: string[]) => void;
  onUpdate: () => void;
  onReconnect: () => void;
  onDisconnect: () => void;
}) {
  const saved = connection.accounts.filter((account) => account.chosen).map((account) => account.id);
  const [chosen, setChosen] = useState(saved);
  const ended = connection.status !== "ACTIVE";
  const changed = saved.length !== chosen.length || saved.some((id) => !chosen.includes(id));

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
      {connection.accounts.map((account) => (
        <label className="connect-permission" key={account.id}>
          <input
            checked={chosen.includes(account.id)}
            disabled={busy || ended}
            onChange={(event) => setChosen(event.target.checked
              ? [...chosen, account.id]
              : chosen.filter((id) => id !== account.id))}
            type="checkbox"
          />
          <span>
            <strong>{account.name}</strong>
            <span>
              {[account.accountNumberLast4 && `•••• ${account.accountNumberLast4}`, account.currency,
                account.reportedBalance && `${connection.institutionName} says ${formatMoney(account.reportedBalance, account.currency)}`]
                .filter(Boolean).join(" · ")}
            </span>
          </span>
        </label>
      ))}
      {!ended && connection.accounts.length === 0 && (
        <p className="accounts-description">It reported no account that FINWATCH can follow.</p>
      )}
      <div className="connection-actions">
        {ended ? <Button disabled={busy} onClick={onReconnect} type="button" variant="primary">Approve again</Button>
          : changed ? (
            <Button disabled={busy} onClick={() => onChoose(chosen)} type="button" variant="primary">Save my choice</Button>
          ) : (
            <Button disabled={busy} onClick={onUpdate} type="button" variant="secondary">
              {updating ? "Updating…" : "Update now"}
            </Button>
          )}
        <Button className="button-remove" disabled={busy} onClick={onDisconnect} type="button" variant="quiet">
          Disconnect
        </Button>
      </div>
    </li>
  );
}
