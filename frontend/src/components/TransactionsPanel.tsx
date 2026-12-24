import type { Transaction } from "../data/demoData";
import { Icon } from "./Icon";

export type TransactionFilter = "all" | "income" | "expense";

interface TransactionsPanelProps {
  transactions: Transaction[];
  filter: TransactionFilter;
  onFilterChange: (filter: TransactionFilter) => void;
  onRecord: () => void;
  search: string;
}

const filters: { label: string; value: TransactionFilter }[] = [
  { label: "All activity", value: "all" },
  { label: "Income", value: "income" },
  { label: "Expenses", value: "expense" },
];

function formatAmount(amount: number) {
  return new Intl.NumberFormat("en-GH", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(amount);
}

export function TransactionsPanel({
  transactions,
  filter,
  onFilterChange,
  onRecord,
  search,
}: TransactionsPanelProps) {
  return (
    <section className="panel transactions-panel" aria-labelledby="transactions-title">
      <div className="panel-heading transactions-heading">
        <div>
          <p className="section-kicker">YOUR MONEY, IN MOTION</p>
          <h2 id="transactions-title">Recent transactions</h2>
        </div>
        <button className="text-button transactions-view-all" onClick={() => onFilterChange("all")}>
          View all <Icon name="arrow-right" size={15} />
        </button>
      </div>

      <div className="transaction-toolbar">
        <div className="filter-tabs" role="group" aria-label="Filter transactions">
          {filters.map((item) => (
            <button
              key={item.value}
              className={`filter-tab${filter === item.value ? " filter-tab-active" : ""}`}
              aria-pressed={filter === item.value}
              onClick={() => onFilterChange(item.value)}
            >
              {item.label}
            </button>
          ))}
        </div>
        <button className="icon-button filter-button" aria-label="Transaction filters">
          <Icon name="filter" size={17} />
        </button>
      </div>

      {transactions.length > 0 ? (
        <>
          <div className="transaction-table-head" aria-hidden="true">
            <span>DESCRIPTION</span>
            <span>CATEGORY</span>
            <span>DATE</span>
            <span className="amount-heading">AMOUNT</span>
            <span />
          </div>
          <ul className="transaction-list">
            {transactions.map((transaction) => (
              <li className="transaction-row" key={transaction.id}>
                <div className="transaction-description">
                  <span className={`transaction-avatar avatar-${transaction.tone}`}>
                    {transaction.initials}
                  </span>
                  <span className="transaction-copy">
                    <strong>{transaction.name}</strong>
                    <span>{transaction.detail}</span>
                  </span>
                </div>
                <span className="transaction-category">{transaction.category}</span>
                <span className="transaction-date">{transaction.date}</span>
                <strong className={`transaction-amount ${transaction.kind}`}>
                  {transaction.kind === "income" ? "+" : "−"} GH₵ {formatAmount(transaction.amount)}
                </strong>
                <button className="icon-button row-more" aria-label={`More options for ${transaction.name}`}>
                  <Icon name="more" size={18} />
                </button>
              </li>
            ))}
          </ul>
        </>
      ) : (
        <div className="empty-state" role="status">
          <span className="empty-icon"><Icon name="search" size={21} /></span>
          <strong>{search ? "No matching transactions" : "Nothing in this filter yet"}</strong>
          <span>{search ? "Try another search or clear the search field." : "Try another filter or record a sample transaction."}</span>
          <button className="text-button" onClick={onRecord}>Record a transaction</button>
        </div>
      )}
      <p className="sample-note">
        Sample activity only <span>·</span> Not connected to a financial account
      </p>
    </section>
  );
}
