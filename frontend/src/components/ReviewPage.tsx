import { useCallback, useEffect, useState } from "react";
import { listAccounts } from "../api/accountApi";
import {
  decideReview, listReviews, type Decision, type Review, type ReviewItem, type ReviewReason,
} from "../api/connectionApi";
import { formatDate } from "../utils/dates";
import { formatMoney } from "../utils/money";
import { useIsPhone } from "../utils/useIsPhone";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { Icon } from "./Icon";
import { Loading } from "./Loading";

interface Question {
  title: string;
  explanation: string;
  /** What the first and the second payment are. */
  labels: [string, string];
  /** The first answer is what FINWATCH suggests. */
  answers: [Decision, string][];
}

function questionFor(review: Review): Question {
  const moneyIn = !review.amount.startsWith("-");
  const questions: Record<ReviewReason, Question> = {
    POSSIBLE_DUPLICATE: {
      title: "Is this the same payment?",
      explanation: "The amount is the same, but the dates are not.",
      labels: ["The bank reported", "You already have"],
      answers: [["CONFIRM", "Yes, the same"], ["SEPARATE", "No, add it too"], ["IGNORE", "Leave it out"]],
    },
    POSSIBLE_TRANSFER: {
      title: "Did you move this money between your own accounts?",
      explanation: "The same amount left one account and reached another.",
      labels: ["One account", "The other account"],
      answers: [["CONFIRM", "Yes, one transfer"], ["SEPARATE", "No, two payments"]],
    },
    POSSIBLE_REVERSAL: {
      title: "Was this money given back?",
      explanation: "It looks like an earlier payment that was cancelled.",
      labels: ["The bank reported", "The earlier payment"],
      answers: [
        ["CONFIRM", "Yes, cancel both"],
        ["SEPARATE", moneyIn ? "No, it is income" : "No, it is an expense"],
        ["IGNORE", "Leave it out"],
      ],
    },
    CHANGED: {
      title: "The bank changed this payment",
      explanation: "Your record still has the first version.",
      labels: ["The bank says now", "Your record"],
      answers: [["CONFIRM", "Use the bank’s version"], ["SEPARATE", "Keep my record"]],
    },
    WITHDRAWN: {
      title: "The bank no longer shows this payment",
      explanation: "It may have been cancelled.",
      labels: ["The bank had reported", "Your record"],
      answers: [["CONFIRM", "Take it out"], ["SEPARATE", "Keep my record"]],
    },
  };
  return questions[review.reason];
}

interface ReviewPageProps {
  onBack: () => void;
}

/** Payments FINWATCH is not sure about. A computer lists them; a phone asks one at a time. */
export function ReviewPage({ onBack }: ReviewPageProps) {
  const isPhone = useIsPhone();
  const [reviews, setReviews] = useState<Review[] | null>(null);
  const [names, setNames] = useState<Map<string, string>>(new Map());
  const [position, setPosition] = useState(0);
  const [busy, setBusy] = useState("");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const load = useCallback(async () => {
    try {
      const [list, accounts] = await Promise.all([listReviews(), listAccounts(true)]);
      setNames(new Map(accounts.map((account) => [account.id, account.name])));
      setReviews(list);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "The payments could not be loaded.");
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function answer(review: Review, decision: Decision) {
    setBusy(review.id);
    setError("");
    setNotice("");
    try {
      await decideReview(review.id, decision);
      setNotice("Your answer was saved.");
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "Your answer could not be saved. Try again.");
    } finally {
      // One answer can settle another question, or raise a new one.
      await load();
      setBusy("");
    }
  }

  const count = reviews?.length ?? 0;
  const place = count > 0 ? position % count : 0;
  const card = (review: Review) => (
    <ReviewCard
      busy={busy !== ""}
      key={review.id}
      names={names}
      onAnswer={(decision) => void answer(review, decision)}
      review={review}
    />
  );

  return (
    <section aria-labelledby="review-heading" className="review-page">
      <Button className="review-back" onClick={onBack} type="button" variant="quiet">
        <Icon name="arrow-left" size={17} /> Accounts
      </Button>
      <h2 id="review-heading">Payments to review</h2>
      {error && <p className="accounts-message accounts-error" role="alert">{error}</p>}
      {notice && <p className="accounts-message accounts-success" role="status">{notice}</p>}
      {!reviews ? (
        error ? <Button onClick={() => { setError(""); void load(); }} type="button" variant="secondary">Try again</Button>
          : <Loading label="Loading the payments…" />
      ) : count === 0 ? (
        <EmptyState
          description="When your bank reports a payment FINWATCH is not sure about, it asks you here."
          kind="Transactions"
          title="Nothing to review"
        >
          <Button onClick={onBack}>Back to accounts</Button>
        </EmptyState>
      ) : (
        <>
          <p className="accounts-description">
            FINWATCH is not sure about {count === 1 ? "this one" : "these"}, so nothing changes until you answer.
            Check the date and amount first, because an answer cannot be undone here.
          </p>
          {isPhone ? (
            <>
              {card(reviews[place])}
              {count > 1 && (
                <div className="review-steps">
                  <span>{place + 1} of {count}</span>
                  <Button disabled={busy !== ""} onClick={() => setPosition(place + 1)} type="button" variant="quiet">
                    Decide later <Icon name="arrow-right" size={16} />
                  </Button>
                </div>
              )}
            </>
          ) : <div className="review-list">{reviews.map(card)}</div>}
        </>
      )}
    </section>
  );
}

function ReviewCard({ review, names, busy, onAnswer }: {
  review: Review;
  names: Map<string, string>;
  busy: boolean;
  onAnswer: (decision: Decision) => void;
}) {
  const question = questionFor(review);
  const other = review.otherLine ?? review.record;
  return (
    <article aria-label={question.title} className="review-card surface-card">
      <div>
        <h3>{question.title}</h3>
        <p className="connect-note">{question.explanation}</p>
      </div>
      <div className="review-sides">
        <Side currency={review.currency} item={review} label={question.labels[0]} names={names} />
        {other && <Side currency={review.currency} item={other} label={question.labels[1]} names={names} />}
      </div>
      <div className="review-answers">
        {question.answers.map(([decision, label], index) => (
          <Button
            disabled={busy}
            key={decision}
            onClick={() => onAnswer(decision)}
            type="button"
            variant={index === 0 ? "primary" : decision === "IGNORE" ? "quiet" : "secondary"}
          >
            {label}
          </Button>
        ))}
      </div>
    </article>
  );
}

function Side({ label, item, currency, names }: {
  label: string;
  item: ReviewItem;
  currency: string;
  names: Map<string, string>;
}) {
  const moneyIn = !item.amount.startsWith("-");
  return (
    <div className="review-side">
      <span className="field-label">{label}</span>
      <strong className={moneyIn ? "review-money-in" : ""}>
        {moneyIn ? "+" : ""}{formatMoney(item.amount, currency)}
      </strong>
      <span>{item.description || "No description"}</span>
      <span className="connect-note">{formatDate(item.occurredOn)} · {names.get(item.accountId) ?? "Account"}</span>
    </div>
  );
}
