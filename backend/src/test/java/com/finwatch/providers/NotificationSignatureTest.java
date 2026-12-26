package com.finwatch.providers;

import com.finwatch.providers.infrastructure.NotificationSignature;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.time.Instant;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationSignatureTest {
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final byte[] BODY = "{\"id\":\"1\"}".getBytes();

    @Test
    void acceptsOnlyTheRightSecretBodyAndTime() throws Exception {
        String time = String.valueOf(NOW.getEpochSecond());
        String signature = sign("secret", time, BODY);

        assertThat(NotificationSignature.isGenuine("secret", time, BODY, signature, NOW)).isTrue();
        assertThat(NotificationSignature.isGenuine("other", time, BODY, signature, NOW)).isFalse();
        assertThat(NotificationSignature.isGenuine("secret", time, "{}".getBytes(), signature, NOW)).isFalse();
        assertThat(NotificationSignature.isGenuine("secret", time + "1", BODY, signature, NOW)).isFalse();
        assertThat(NotificationSignature.isGenuine("secret", time, BODY, signature, NOW.plusSeconds(301))).isFalse();
        assertThat(NotificationSignature.isGenuine("secret", time, BODY, signature, NOW.minusSeconds(301))).isFalse();
    }

    @Test
    void refusesMissingOrBrokenParts() {
        assertThat(NotificationSignature.isGenuine("", "1800000000", BODY, "00", NOW)).isFalse();
        assertThat(NotificationSignature.isGenuine(null, "1800000000", BODY, "00", NOW)).isFalse();
        assertThat(NotificationSignature.isGenuine("secret", null, BODY, "00", NOW)).isFalse();
        assertThat(NotificationSignature.isGenuine("secret", "soon", BODY, "00", NOW)).isFalse();
        assertThat(NotificationSignature.isGenuine("secret", "1800000000", BODY, null, NOW)).isFalse();
        assertThat(NotificationSignature.isGenuine("secret", "1800000000", BODY, "not hex", NOW)).isFalse();
    }

    static String sign(String secret, String time, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(), "HmacSHA256"));
        mac.update((time + ".").getBytes());
        return HexFormat.of().formatHex(mac.doFinal(body));
    }
}
