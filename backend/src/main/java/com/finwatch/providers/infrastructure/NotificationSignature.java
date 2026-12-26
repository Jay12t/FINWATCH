package com.finwatch.providers.infrastructure;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Checks an HMAC-SHA256 signature over {@code timestamp.body}, for adapters whose provider signs its
 * notifications this way. Old ones are refused, so a recorded notification cannot be sent again later.
 */
public final class NotificationSignature {
    private static final Duration TOLERANCE = Duration.ofMinutes(5);

    private NotificationSignature() {
    }

    public static boolean isGenuine(String secret, String timestamp, byte[] body, String signature, Instant now) {
        if (secret == null || secret.isBlank() || timestamp == null || !timestamp.matches("[0-9]{1,12}")
                || signature == null) {
            return false;
        }
        Duration age = Duration.between(Instant.ofEpochSecond(Long.parseLong(timestamp)), now).abs();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            byte[] expected = mac.doFinal(body);
            return MessageDigest.isEqual(expected, HexFormat.of().parseHex(signature))
                    && age.compareTo(TOLERANCE) <= 0;
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            return false;
        }
    }
}
