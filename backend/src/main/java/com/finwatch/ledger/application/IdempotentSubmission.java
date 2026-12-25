package com.finwatch.ledger.application;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.function.Supplier;

/** Rules shared by every endpoint that must not apply the same submission twice. */
public final class IdempotentSubmission {
    private static final int MAX_ATTEMPTS = 3;
    /** Keeps client keys apart from internal ones such as "opening-balance:". */
    private static final String CLIENT_KEY_PREFIX = "client:";

    private IdempotentSubmission() {
    }

    public static String clientKey(String key) {
        if (key == null || !key.matches("[A-Za-z0-9_-]{16,100}")) {
            throw TransactionException.invalid(
                    "Idempotency-Key must be 16 to 100 letters, digits, hyphens or underscores.");
        }
        return CLIENT_KEY_PREFIX + key;
    }

    /** Hashes the fields that identify a submission. Free text must come last. */
    public static byte[] hash(Object... fields) {
        StringBuilder value = new StringBuilder();
        for (Object field : fields) {
            value.append(value.isEmpty() ? "" : "|").append(field);
        }
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(value.toString().getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", exception);
        }
    }

    public static void requireSameRequest(byte[] storedHash, byte[] requestHash) {
        if (!MessageDigest.isEqual(storedHash, requestHash)) {
            throw TransactionException.conflict(
                    "This submission was already used for something different. Start a new one.");
        }
    }

    /**
     * Runs an action that opens its own database transaction. A concurrent duplicate loses on a unique
     * key and rolls back. Running it again finds the winner and returns that result.
     */
    public static <T> T withRetry(Supplier<T> action) {
        for (int attempt = 1; ; attempt++) {
            try {
                return action.get();
            } catch (DuplicateKeyException | PessimisticLockingFailureException exception) {
                if (attempt == MAX_ATTEMPTS) {
                    throw TransactionException.conflict("Another change is in progress. Try again.");
                }
            }
        }
    }
}
