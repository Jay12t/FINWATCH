import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { policies } from "../content/policies";
import { Button } from "./Button";
import { Icon } from "./Icon";
import { PolicyText } from "./PolicyPage";

/** Close enough to the end to count, because phones and zoomed pages rarely land on the exact pixel. */
const END_MARGIN = 24;

/** Shows both policies in one scrolling window. "I agree" can be pressed once the end has been reached. */
export function PolicyAgreement({ onAgree, onClose }: { onAgree: () => void; onClose: () => void }) {
  const text = useRef<HTMLDivElement>(null);
  const [read, setRead] = useState(0);
  const [reachedEnd, setReachedEnd] = useState(false);

  function measure() {
    const box = text.current;
    if (!box) return;
    const left = box.scrollHeight - box.clientHeight - box.scrollTop;
    const whole = box.scrollHeight - box.clientHeight;
    if (left <= END_MARGIN) setReachedEnd(true);
    setRead(left <= END_MARGIN ? 1 : box.scrollTop / whole);
  }

  useEffect(() => {
    const before = document.activeElement;
    // So that the arrow and Page Down keys scroll the text straight away.
    text.current?.focus();
    measure();
    return () => {
      if (before instanceof HTMLElement) before.focus();
    };
  }, []);

  useEffect(() => {
    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === "Escape") onClose();
    }
    window.addEventListener("keydown", closeOnEscape);
    return () => window.removeEventListener("keydown", closeOnEscape);
  }, [onClose]);

  return createPortal(
    <div className="account-form-backdrop" onMouseDown={(event) => {
      if (event.target === event.currentTarget) onClose();
    }}>
      <section
        aria-labelledby="policy-agreement-title"
        aria-modal="true"
        className="account-form-dialog policy-agreement surface-card"
        role="dialog"
      >
        <div className="account-form-heading">
          <h2 id="policy-agreement-title">Read before you join</h2>
          <Button aria-label="Close" onClick={onClose} type="button" variant="quiet">
            <Icon name="x" size={20} />
          </Button>
        </div>
        <div aria-hidden="true" className="policy-agreement-progress">
          <span style={{ transform: `scaleX(${read})` }} />
        </div>
        <div
          aria-label="Terms of Service and Privacy Policy"
          className="policy-agreement-text policy-card"
          onScroll={measure}
          ref={text}
          role="region"
          tabIndex={0}
        >
          <p className="policy-warning" role="note">These are drafts. A lawyer has not checked them yet.</p>
          {(["terms", "privacy"] as const).map((kind) => (
            <article aria-labelledby={`${kind}-heading`} key={kind}>
              <h3 id={`${kind}-heading`}>{policies[kind].title}</h3>
              <PolicyText heading="h4" policy={kind} />
            </article>
          ))}
        </div>
        <p aria-live="polite" className="policy-agreement-hint">
          {reachedEnd ? "You have reached the end." : "Scroll to the end to continue."}
        </p>
        <div className="account-form-actions">
          <Button onClick={onClose} type="button" variant="secondary">Not now</Button>
          <Button disabled={!reachedEnd} onClick={onAgree} type="button">I agree</Button>
        </div>
      </section>
    </div>,
    document.body,
  );
}
