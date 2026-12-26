package com.finwatch.providers.application;

/** A provider could not do what was asked. The message is for logs, and never holds what the provider sent. */
public class ProviderException extends RuntimeException {
    private final Problem problem;

    public ProviderException(Problem problem, String message) {
        super(message);
        this.problem = problem;
    }

    public Problem problem() {
        return problem;
    }

    public enum Problem {
        /** No answer, or an answer that says to try later. */
        UNAVAILABLE,
        RATE_LIMITED,
        /** The person has to approve again at their institution. */
        AUTHORIZATION_ENDED,
        /** The provider understood and refused. Trying again will not help. */
        REFUSED,
        /** The answer was not what the provider's documentation promises. */
        UNUSABLE_ANSWER
    }
}
