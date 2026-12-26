// From Uiverse.io by Smit-Prajapati - https://uiverse.io/Smit-Prajapati/smart-liger-5
// MIT License, Copyright (c) Smit-Prajapati (Smit Prajapati)
import { useState } from "react";
import { BrandMark } from "./BrandMark";
import { Icon } from "./Icon";

const benefits = [
  { icon: "activity" as const, title: "Track", text: "Every payment, in and out, across all your accounts." },
  { icon: "cash" as const, title: "Save", text: "Set a goal and watch it fill up as you go." },
  { icon: "sparkles" as const, title: "Understand", text: "See where your money really goes each month." },
];

/** A tilting glass card. Its round buttons switch between what FINWATCH does. */
export function BenefitCard({ onStart }: { onStart: () => void }) {
  const [current, setCurrent] = useState(0);
  // Touch screens have no hover, so the first tap brings the card to life there.
  const [touched, setTouched] = useState(false);

  return (
    <section aria-label="What you can do" className={`tilt-card${touched ? " tilt-card-lively" : ""}`}>
      <div className="tilt-card-body">
        <div aria-hidden="true" className="tilt-card-rings">
          <span /><span /><span /><span />
          <span className="tilt-card-logo"><BrandMark /></span>
        </div>
        <div className="tilt-card-glass" />
        <div aria-live="polite" className="tilt-card-content">
          <h2>{benefits[current].title}</h2>
          <p>{benefits[current].text}</p>
        </div>
        <div className="tilt-card-bottom">
          <div className="tilt-card-buttons">
            {benefits.map((benefit, index) => (
              <button
                aria-label={benefit.title}
                aria-pressed={index === current}
                key={benefit.title}
                onClick={() => {
                  setCurrent(index);
                  setTouched(true);
                }}
                type="button"
              >
                <Icon name={benefit.icon} size={16} />
              </button>
            ))}
          </div>
          <button className="tilt-card-start" onClick={onStart} type="button">
            Get started <Icon name="chevron-right" size={15} />
          </button>
        </div>
      </div>
    </section>
  );
}
