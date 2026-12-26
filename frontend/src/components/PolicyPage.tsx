import { useEffect } from "react";
import { policies, policyUpdated, type PolicyKind } from "../content/policies";
import { Button } from "./Button";

/** The summary and numbered sections, shared by the full page and the window at sign-up. */
export function PolicyText({ policy, heading: Heading }: { policy: PolicyKind; heading: "h2" | "h4" }) {
  const { summary, sections } = policies[policy];
  return (
    <>
      <section aria-labelledby={`${policy}-summary`} className="policy-summary">
        <Heading id={`${policy}-summary`}>In short</Heading>
        <ul>{summary.map((point) => <li key={point}>{point}</li>)}</ul>
      </section>
      {sections.map((section, index) => (
        <section aria-labelledby={`${policy}-${index}`} key={section.title}>
          <Heading id={`${policy}-${index}`}>{index + 1}. {section.title}</Heading>
          {section.body.map((part, position) => typeof part === "string"
            ? <p key={position}>{part}</p>
            : <ul key={position}>{part.map((point) => <li key={point}>{point}</li>)}</ul>)}
        </section>
      ))}
    </>
  );
}

export function PolicyPage({ policy, onBack, onOpen }: {
  policy: PolicyKind;
  onBack: () => void;
  onOpen: (policy: PolicyKind) => void;
}) {
  const { title } = policies[policy];
  const other: PolicyKind = policy === "terms" ? "privacy" : "terms";

  // Newer browsers return a promise from scrollTo, which an effect must not return.
  useEffect(() => {
    void window.scrollTo(0, 0);
  }, [policy]);

  return (
    <main className="policy-page">
      <article className="policy-card surface-card" aria-labelledby="policy-title">
        <header>
          <h1 id="policy-title">{title}</h1>
          <p>Last updated {policyUpdated}</p>
        </header>
        <p className="policy-warning" role="note">
          This is a draft. A lawyer has not checked it yet.
        </p>
        <PolicyText heading="h2" policy={policy} />
        <div className="policy-actions">
          <Button onClick={onBack} type="button">Back to FINWATCH</Button>
          <Button onClick={() => onOpen(other)} type="button" variant="secondary">
            Read the {policies[other].title}
          </Button>
        </div>
      </article>
    </main>
  );
}
