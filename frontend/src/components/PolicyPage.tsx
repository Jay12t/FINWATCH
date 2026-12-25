import { Button } from "./Button";

export type PolicyKind = "terms" | "privacy";

export function PolicyPage({
  policy,
  onBack,
}: {
  policy: PolicyKind;
  onBack: () => void;
}) {
  const isTerms = policy === "terms";

  return (
    <main className="policy-page">
      <section className="policy-card surface-card" aria-labelledby="policy-title">
        <p className="auth-kicker">FINWATCH DEVELOPMENT PLACEHOLDER</p>
        <h1 id="policy-title">{isTerms ? "Terms of Service" : "Privacy Policy"}</h1>
        <p className="policy-warning" role="note">
          This placeholder is for development only. It is not a published or legally approved policy.
          Do not rely on it as legal advice or as final terms governing use of FINWATCH.
        </p>
        <p>
          FINWATCH is not yet operating under a formally published {isTerms ? "Terms of Service" : "Privacy Policy"}.
          The final policy will explain the applicable service rules, data uses, retention, rights, and contact details.
        </p>
        <Button onClick={onBack} type="button">Back to registration</Button>
      </section>
    </main>
  );
}
