import { useEffect, useState, type FormEvent } from "react";
import {
  getOnboardingStatus,
  saveCountryOfResidence,
  saveSecurityQuestion,
} from "../api/authApi";
import { Button } from "./Button";
import { TextField } from "./TextField";

const stages = ["Personal information", "Identity check", "Security", "Complete"];
const securityQuestions = [
  { id: "first_school", label: "What was the name of your first school?" },
  { id: "first_pet", label: "What was the name of your first pet?" },
  { id: "childhood_city", label: "In what city did you spend most of your childhood?" },
];

export function OnboardingPage({ onDone }: { onDone: () => void }) {
  const [stage, setStage] = useState(0);
  const [countryCode, setCountryCode] = useState("");
  const [questionId, setQuestionId] = useState("");
  const [answer, setAnswer] = useState("");
  const [profileComplete, setProfileComplete] = useState(false);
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
        setCountryCode(status.countryCode ?? "");
        setProfileComplete(status.profileComplete);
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

  async function saveProfile(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setError("");
    setNotice("");
    setSubmitting(true);
    try {
      await saveCountryOfResidence(countryCode);
      setProfileComplete(true);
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
        <h1 id="onboarding-title">A few optional steps for your account</h1>
        <p className="auth-description">
          Email-verified users can use basic FINWATCH features. Profile and security details are only requested for their stated purposes.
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
            <h2 id="profile-stage-title">Regional settings</h2>
            <p>Country is used to inform regional settings and service availability. Enter its two-letter ISO country code.</p>
            <form className="auth-form" onSubmit={(event) => void saveProfile(event)}>
              <TextField
                autoComplete="country"
                id="country-code"
                label="Country of residence"
                maxLength={2}
                onChange={(event) => setCountryCode(event.target.value.toUpperCase())}
                placeholder="e.g. GH"
                required
                value={countryCode}
              />
              <p className="field-hint">
                Phone number is not collected because phone-based recovery and security notifications are not yet available.
                Residential address is not needed for a current FINWATCH feature.
              </p>
              {error && <p className="form-error-message" role="alert">{error}</p>}
              <Button disabled={submitting} type="submit">{submitting ? "Saving…" : "Save and continue"}</Button>
            </form>
            <button className="onboarding-skip" onClick={() => setStage(1)} type="button">Skip for now</button>
          </section>
        )}

        {stage === 1 && (
          <section aria-labelledby="identity-stage-title">
            <h2 id="identity-stage-title">Identity verification</h2>
            <p>
              Email is verified. Identity verification is not currently connected to a real provider, so your status remains pending.
              FINWATCH does not collect identity documents or biometrics and does not claim you are identity-verified.
            </p>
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
              Email verification is complete. {profileComplete
                ? "Your country preference is saved."
                : "You can add your country later in your onboarding settings."}
              {" "}Identity verification remains unconfigured until a legitimate provider is selected.
            </p>
            <Button onClick={onDone} type="button">Continue to FINWATCH</Button>
          </section>
        )}
      </section>
    </main>
  );
}
