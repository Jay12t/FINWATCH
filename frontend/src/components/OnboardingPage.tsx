import { useEffect, useState, type FormEvent } from "react";
import {
  getOnboardingStatus,
  saveCountryOfResidence,
  saveSecurityQuestion,
} from "../api/authApi";
import { getCountryServices, type CountryServices } from "../api/countryApi";
import { Button } from "./Button";
import { CountrySelect } from "./CountrySelect";
import { TextField } from "./TextField";

const stages = ["Country", "Identity check", "Security", "Complete"];
const securityQuestions = [
  { id: "first_school", label: "What was the name of your first school?" },
  { id: "first_pet", label: "What was the name of your first pet?" },
  { id: "childhood_city", label: "In what city did you spend most of your childhood?" },
];

interface OnboardingPageProps {
  /** The saved country, or null when the user still has to choose one. */
  countryCode: string | null;
  signOutError: string;
  signOutPending: boolean;
  onCountrySaved: () => Promise<void>;
  onDone: () => void;
  onSignOut: () => void;
}

export function OnboardingPage({
  countryCode: savedCountryCode,
  signOutError,
  signOutPending,
  onCountrySaved,
  onDone,
  onSignOut,
}: OnboardingPageProps) {
  const [stage, setStage] = useState(0);
  const [countryCode, setCountryCode] = useState(savedCountryCode ?? "");
  const [services, setServices] = useState<CountryServices | null>(null);
  const [questionId, setQuestionId] = useState("");
  const [answer, setAnswer] = useState("");
  const [securityQuestionConfigured, setSecurityQuestionConfigured] = useState(false);
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  useEffect(() => {
    let active = true;
    void getOnboardingStatus()
      .then((status) => {
        if (!active) return;
        setSecurityQuestionConfigured(status.securityQuestionConfigured);
      })
      .catch((requestError: unknown) => {
        if (active) setError(requestError instanceof Error ? requestError.message : "Could not load onboarding.");
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (!savedCountryCode) return;
    let active = true;
    setServices(null);
    getCountryServices(savedCountryCode).then(
      (loaded) => { if (active) setServices(loaded); },
      () => undefined, // The identity step then says nothing is available, which is always safe.
    );
    return () => {
      active = false;
    };
  }, [savedCountryCode]);

  async function saveProfile(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setError("");
    setNotice("");
    if (!countryCode) {
      setError("Select your country of residence.");
      return;
    }
    setSubmitting(true);
    try {
      if (countryCode !== savedCountryCode) {
        await saveCountryOfResidence(countryCode);
        await onCountrySaved();
      }
      setStage(1);
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : "Could not save your profile.");
    } finally {
      setSubmitting(false);
    }
  }

  async function saveRecoveryQuestion(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setError("");
    setNotice("");
    setSubmitting(true);
    try {
      await saveSecurityQuestion(questionId, answer);
      setSecurityQuestionConfigured(true);
      setAnswer("");
      setNotice("Your recovery question is protected and can only be used with email verification.");
      setStage(3);
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : "Could not save the recovery question.");
    } finally {
      setSubmitting(false);
    }
  }

  if (loading) {
    return <main className="onboarding-page" aria-busy="true"><p role="status">Loading your setup…</p></main>;
  }

  return (
    <main className="onboarding-page">
      <section className="onboarding-card surface-card" aria-labelledby="onboarding-title">
        <p className="auth-kicker">FINWATCH ACCOUNT SETUP</p>
        <h1 id="onboarding-title">Set up your account</h1>
        <p className="auth-description">
          Your country is required. The other steps are optional.
        </p>
        <ol className="onboarding-progress" aria-label="Onboarding progress">
          {stages.map((label, index) => (
            <li aria-current={index === stage ? "step" : undefined} key={label}>
              <span>{index + 1}</span>{label}
            </li>
          ))}
        </ol>

        {stage === 0 && (
          <section aria-labelledby="profile-stage-title">
            <h2 id="profile-stage-title">Where do you live?</h2>
            <p>FINWATCH uses your country to suggest your currency and show which services are available to you.</p>
            <form className="auth-form" noValidate onSubmit={(event) => void saveProfile(event)}>
              <CountrySelect
                disabled={submitting}
                id="onboarding-country"
                onChange={setCountryCode}
                value={countryCode}
              />
              {error && <p className="form-error-message" role="alert">{error}</p>}
              <Button disabled={submitting} type="submit">{submitting ? "Saving…" : "Save and continue"}</Button>
            </form>
          </section>
        )}

        {stage === 1 && (
          <section aria-labelledby="identity-stage-title">
            <h2 id="identity-stage-title">Identity verification</h2>
            {services?.identityVerification === "AVAILABLE" ? (
              <p>Identity verification is being prepared for {services.country.name}. There is nothing to do yet.</p>
            ) : (
              <p>
                Identity verification is currently unavailable{services ? ` in ${services.country.name}` : ""}.
                You can use FINWATCH without it. Please do not send us identity documents or ID numbers.
              </p>
            )}
            {services?.accountConnections !== "AVAILABLE" && (
              <p>Connecting a bank or mobile money account is also unavailable for now, so you add accounts yourself.</p>
            )}
            {error && <p className="form-error-message" role="alert">{error}</p>}
            <div className="onboarding-actions">
              <Button onClick={() => setStage(0)} type="button" variant="secondary">Back</Button>
              <Button onClick={() => setStage(2)} type="button">Continue</Button>
            </div>
          </section>
        )}

        {stage === 2 && (
          <section aria-labelledby="security-stage-title">
            <h2 id="security-stage-title">Optional recovery question</h2>
            <p>
              This is optional. Your answer is BCrypt-hashed and is never stored in plaintext.
              It can only add a check to an email-based password reset; it cannot recover an account by itself.
            </p>
            {securityQuestionConfigured ? (
              <>
                <p role="status">A recovery question is already configured.</p>
                <div className="onboarding-actions">
                  <Button onClick={() => setStage(1)} type="button" variant="secondary">Back</Button>
                  <Button onClick={() => setStage(3)} type="button">Continue</Button>
                </div>
              </>
            ) : (
              <form className="auth-form" onSubmit={(event) => void saveRecoveryQuestion(event)}>
                <div className="form-field">
                  <label className="field-label" htmlFor="security-question">Choose a question</label>
                  <select
                    className="text-input"
                    id="security-question"
                    onChange={(event) => setQuestionId(event.target.value)}
                    required
                    value={questionId}
                  >
                    <option value="">Select a question</option>
                    {securityQuestions.map((question) => (
                      <option key={question.id} value={question.id}>{question.label}</option>
                    ))}
                  </select>
                </div>
                <TextField
                  autoComplete="off"
                  id="security-answer"
                  label="Your answer"
                  maxLength={200}
                  onChange={(event) => setAnswer(event.target.value)}
                  required
                  value={answer}
                />
                {error && <p className="form-error-message" role="alert">{error}</p>}
                <div className="onboarding-actions">
                  <Button onClick={() => setStage(1)} type="button" variant="secondary">Back</Button>
                  <Button disabled={submitting} type="submit">{submitting ? "Saving…" : "Save question"}</Button>
                </div>
              </form>
            )}
            {!securityQuestionConfigured && (
              <button className="onboarding-skip" onClick={() => setStage(3)} type="button">Skip for now</button>
            )}
          </section>
        )}

        {stage === 3 && (
          <section aria-labelledby="complete-stage-title">
            <h2 id="complete-stage-title">Your account is ready</h2>
            {notice && <p role="status">{notice}</p>}
            <p>
              Your email is verified and your country is saved. You can change your country in Settings.
            </p>
            <Button onClick={onDone} type="button">Continue to FINWATCH</Button>
          </section>
        )}

        {signOutError && <p className="form-error-message" role="alert">{signOutError}</p>}
        <button className="onboarding-skip" disabled={signOutPending} onClick={onSignOut} type="button">
          {signOutPending ? "Signing out…" : "Sign out"}
        </button>
      </section>
    </main>
  );
}
