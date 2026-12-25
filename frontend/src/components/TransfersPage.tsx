import { useCallback, useEffect, useState } from "react";
import { listAccounts, type FinancialAccount } from "../api/accountApi";
import { listTransfers, type TransferHistory } from "../api/transferApi";
import { formatDate } from "../utils/dates";
import { formatMoney } from "../utils/money";
import { useIsPhone } from "../utils/useIsPhone";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { Loading } from "./Loading";
import { PhoneTransferList } from "./PhoneTransferList";
import { TransferDetails } from "./TransferDetails";
import { destinationsFor, TransferForm } from "./TransferForm";

const pageSize = 25;

interface TransfersPageProps {
  /** Opens the form at once, for a shortcut on another page. */
  startAdding?: boolean;
  onStarted?: () => void;
  onOpenAccounts: () => void;
}

export function TransfersPage({ startAdding = false, onStarted, onOpenAccounts }: TransfersPageProps) {
  const isPhone = useIsPhone();
  const [data, setData] = useState<{ accounts: FinancialAccount[]; history: TransferHistory } | null>(null);
  const [loadError, setLoadError] = useState("");
  const [notice, setNotice] = useState("");
  const [page, setPage] = useState(0);
  const [refreshCount, setRefreshCount] = useState(0);
  const [adding, setAdding] = useState(startAdding);
  const [detailsId, setDetailsId] = useState("");
  const closeDetails = useCallback(() => setDetailsId(""), []);

  // The shortcut counts once: coming back later must not open the form again.
  useEffect(() => onStarted?.(), []);

  const refresh = () => setRefreshCount((count) => count + 1);

  useEffect(() => {
    let current = true;
    setLoadError("");
    Promise.all([listAccounts(), listTransfers(page, pageSize)]).then(
      ([accounts, history]) => { if (current) setData({ accounts, history }); },
      (error: unknown) => {
        if (current) setLoadError(error instanceof Error ? error.message : "Your transfers could not be loaded.");
      },
    );
    return () => {
      current = false;
    };
  }, [page, refreshCount]);

  const usable = data?.accounts.filter((account) =>
    account.status === "ACTIVE" && account.accountClass === "ASSET") ?? [];
  const canTransfer = usable.some((account) => destinationsFor(account, usable).length > 0);

  return (
    <section className="accounts-page transfers-page" aria-label="Transfers">
      <div className="accounts-toolbar">
        <p className="accounts-description">Transfers are not income or expenses, so your total stays the same.</p>
        {canTransfer && (
          <Button aria-label="New transfer" onClick={() => {
            setNotice("");
            setAdding(true);
          }}>
            <Icon name="swap" size={17} /> {isPhone ? "New" : "New transfer"}
          </Button>
        )}
      </div>

      {notice && <p className="accounts-message accounts-success" role="status">{notice}</p>}
      {loadError && (
        <div className="accounts-load-error" role="alert">
          <p>{loadError}</p>
          <Button onClick={refresh} variant="secondary">Try again</Button>
        </div>
      )}

      {!data ? (
        !loadError && <Loading label="Loading your transfers…" />
      ) : (
        <>
          {data.history.items.length > 0 && isPhone ? (
            <PhoneTransferList onOpen={setDetailsId} transfers={data.history.items} />
          ) : data.history.items.length > 0 ? (
            <ul className="transaction-list surface-card" aria-label="Transfers">
              {data.history.items.map((transfer) => (
                <li className="transaction-row" key={transfer.id}>
                  <span aria-hidden="true" className="transaction-icon"><Icon name="swap" size={17} /></span>
                  <div className="transaction-summary">
                    <h3>{transfer.sourceAccountName} to {transfer.destinationAccountName}</h3>
                    <p>
                      {[formatDate(transfer.occurredOn), transfer.description, transfer.reference]
                        .filter(Boolean).join(" · ")}
                    </p>
                  </div>
                  <p className="transaction-amount">{formatMoney(transfer.amount, transfer.currency)}</p>
                  <div className="transaction-action">
                    <Button
                      aria-label={`Details of transfer from ${transfer.sourceAccountName} to ${transfer.destinationAccountName}`}
                      onClick={() => setDetailsId(transfer.id)}
                      type="button"
                      variant="secondary"
                    >
                      Details
                    </Button>
                  </div>
                </li>
              ))}
            </ul>
          ) : canTransfer ? (
            <EmptyState
              title="No transfers yet"
              description="Move money between two of your accounts, such as from your bank to mobile money, and it will appear here."
              kind="Transfers"
            />
          ) : (
            <EmptyState
              title="You need two matching accounts"
              description="Transfers work between two active accounts that hold money in the same currency."
              kind="Transfers"
            >
              <Button onClick={onOpenAccounts}>Go to accounts</Button>
            </EmptyState>
          )}
          {data.history.items.length > 0 && !canTransfer && (
            <p className="accounts-message">
              To make another transfer, you need two active accounts that hold money in the same currency.
            </p>
          )}

          {(page > 0 || data.history.totalItems > pageSize) && (
            <nav className="transaction-pages" aria-label="Transfer pages">
              <Button disabled={page === 0} onClick={() => setPage(page - 1)} variant="secondary">Newer</Button>
              <span>Page {page + 1} of {Math.max(1, Math.ceil(data.history.totalItems / pageSize))}</span>
              <Button
                disabled={(page + 1) * pageSize >= data.history.totalItems}
                onClick={() => setPage(page + 1)}
                variant="secondary"
              >
                Older
              </Button>
            </nav>
          )}
        </>
      )}

      {adding && canTransfer && (
        <TransferForm
          accounts={usable}
          onClose={() => {
            setAdding(false);
            // A request that seemed to fail may still have been saved, so show the real state.
            refresh();
          }}
          onSaved={(transfer) => {
            setAdding(false);
            setPage(0);
            setNotice(`${formatMoney(transfer.amount, transfer.currency)} moved from ${transfer.sourceAccountName} to ${transfer.destinationAccountName}.`);
            refresh();
          }}
        />
      )}
      {detailsId && <TransferDetails onClose={closeDetails} transferId={detailsId} />}
    </section>
  );
}
