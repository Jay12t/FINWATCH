// From Uiverse.io by byllzz - https://uiverse.io/byllzz/rude-bat-50
// MIT License, Copyright (c) byllzz (Bilal Malik)
import { useState } from "react";

// Kinds of account, not companies or amounts: nothing here may look like a partner or a real balance.
const cards = [
  { kind: "Bank", use: "SALARY AND BILLS", note: "In and out", tone: "bank" },
  { kind: "Mobile money", use: "DAILY SPENDING", note: "On the go", tone: "mobile" },
  { kind: "Savings", use: "YOUR GOALS", note: "Set aside", tone: "savings" },
];

/** A decorative wallet that opens on hover, and on tap or Enter where there is no hover. */
export function WalletArt() {
  const [open, setOpen] = useState(false);

  return (
    <button
      aria-label="Bank, mobile money and savings, all in one place"
      aria-pressed={open}
      className="wallet-art"
      onClick={() => setOpen(!open)}
      type="button"
    >
      <span aria-hidden="true" className="wallet-art-back" />
      {cards.map((card) => (
        <span aria-hidden="true" className={`wallet-art-card wallet-art-${card.tone}`} key={card.kind}>
          <span className="wallet-art-row">
            <span className="wallet-art-kind">{card.kind}</span>
            <span className="wallet-art-chip" />
          </span>
          <span className="wallet-art-row wallet-art-row-end">
            <span>
              <span className="wallet-art-label">For</span>
              <span className="wallet-art-value">{card.use}</span>
            </span>
            <span className="wallet-art-secret">
              <span className="wallet-art-stars">••••</span>
              <span className="wallet-art-note">{card.note}</span>
            </span>
          </span>
        </span>
      ))}
      <span aria-hidden="true" className="wallet-art-pocket">
        <svg fill="none" viewBox="0 0 280 160">
          <path
            className="wallet-art-leather"
            d="M 0 20 C 0 10, 5 10, 10 10 C 20 10, 25 25, 40 25 L 240 25 C 255 25, 260 10, 270 10 C 275 10, 280 10, 280 20 L 280 120 C 280 155, 260 160, 240 160 L 40 160 C 20 160, 0 155, 0 120 Z"
          />
          <path
            className="wallet-art-stitch"
            d="M 8 22 C 8 16, 12 16, 15 16 C 23 16, 27 29, 40 29 L 240 29 C 253 29, 257 16, 265 16 C 268 16, 272 16, 272 22 L 272 120 C 272 150, 255 152, 240 152 L 40 152 C 25 152, 8 152, 8 120 Z"
            strokeDasharray="6 4"
            strokeWidth="1.5"
          />
        </svg>
        <span className="wallet-art-content">
          <span className="wallet-art-reveal">
            <span className="wallet-art-hidden">••••••</span>
            <span className="wallet-art-shown">All in one place</span>
          </span>
          <span className="wallet-art-caption">Your money</span>
          <span className="wallet-art-eye">
            <svg className="wallet-art-eye-closed" viewBox="0 0 24 24">
              <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
              <circle cx="12" cy="12" r="3" />
              <line x1="3" x2="21" y1="3" y2="21" />
            </svg>
            <svg className="wallet-art-eye-open" viewBox="0 0 24 24">
              <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
              <circle cx="12" cy="12" r="3" />
            </svg>
          </span>
        </span>
      </span>
    </button>
  );
}
