package com.finwatch.providers.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Encrypts provider tokens and account numbers with AES-256-GCM. Each value is tied to the row it belongs
 * to, so a copy placed in another row cannot be opened. The keys come from the environment. Without one,
 * nothing can be connected.
 *
 * <p>Keys are written as {@code name:base64,older:base64}. The first encrypts; all of them decrypt.
 */
@Component
public class TokenVault {
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecureRandom random = new SecureRandom();
    private final Map<String, SecretKeySpec> keys = new LinkedHashMap<>();

    public TokenVault(@Value("${finwatch.provider-token-keys:}") String configured) {
        for (String entry : configured.split(",")) {
            if (entry.isBlank()) {
                continue;
            }
            String[] parts = entry.trim().split(":", 2);
            byte[] key;
            try {
                key = Base64.getDecoder().decode(parts.length == 2 ? parts[1] : "");
            } catch (IllegalArgumentException exception) {
                key = new byte[0];
            }
            // The message must not repeat the setting, because it would put a key in the log.
            if (!parts[0].matches("[a-zA-Z0-9]{1,16}") || key.length != 32) {
                throw new IllegalStateException(
                        "FINWATCH_PROVIDER_TOKEN_KEYS must hold name:key pairs with 32-byte keys in Base64.");
            }
            keys.put(parts[0], new SecretKeySpec(key, "AES"));
        }
    }

    public boolean ready() {
        return !keys.isEmpty();
    }

    public String seal(String value, Object owner) {
        Map.Entry<String, SecretKeySpec> key = keys.entrySet().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("No provider token key is configured."));
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        byte[] sealed = run(Cipher.ENCRYPT_MODE, key.getValue(), iv, value.getBytes(StandardCharsets.UTF_8), owner);
        byte[] whole = Arrays.copyOf(iv, iv.length + sealed.length);
        System.arraycopy(sealed, 0, whole, iv.length, sealed.length);
        return key.getKey() + ":" + Base64.getEncoder().encodeToString(whole);
    }

    public String open(String sealed, Object owner) {
        String[] parts = sealed.split(":", 2);
        SecretKeySpec key = keys.get(parts[0]);
        if (key == null) {
            throw new IllegalStateException("The key for a stored provider value is missing.");
        }
        byte[] whole = Base64.getDecoder().decode(parts[1]);
        return new String(run(Cipher.DECRYPT_MODE, key, Arrays.copyOf(whole, IV_BYTES),
                Arrays.copyOfRange(whole, IV_BYTES, whole.length), owner), StandardCharsets.UTF_8);
    }

    private static byte[] run(int mode, SecretKeySpec key, byte[] iv, byte[] value, Object owner) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(owner.toString().getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(value);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("A stored provider value could not be read.");
        }
    }
}
