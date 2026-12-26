// From Uiverse.io by Smit-Prajapati - https://uiverse.io/Smit-Prajapati/spicy-rat-83
// MIT License, Copyright (c) Smit-Prajapati (Smit Prajapati)
import { BrandMark } from "./BrandMark";

/** The logo, from which the name slides out when the page opens and on hover. */
export function BrandReveal({ onClick }: { onClick: () => void }) {
  return (
    <button aria-label="FINWATCH home" className="landing-brand brand-reveal" onClick={onClick} type="button">
      <BrandMark />
      <span className="brand-reveal-name">
        <span>FINWATCH<span className="brand-dot">.</span></span>
      </span>
    </button>
  );
}
