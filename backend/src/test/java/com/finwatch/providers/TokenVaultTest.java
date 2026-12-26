package com.finwatch.providers;

import com.finwatch.providers.application.TokenVault;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenVaultTest {
    private static final String FIRST = "a:" + Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());
    private static final String SECOND = "b:" + Base64.getEncoder().encodeToString("fedcba9876543210fedcba9876543210".getBytes());

    @Test
    void opensWhatItSealedAndNeverSealsTheSameWayTwice() {
        TokenVault vault = new TokenVault(FIRST);
        String sealed = vault.seal("a token", "row-1");

        assertThat(sealed).startsWith("a:").doesNotContain("a token");
        assertThat(vault.seal("a token", "row-1")).isNotEqualTo(sealed);
        assertThat(vault.open(sealed, "row-1")).isEqualTo("a token");
    }

    @Test
    void refusesAValueThatWasMovedToAnotherRowOrChanged() {
        TokenVault vault = new TokenVault(FIRST);
        String sealed = vault.seal("a token", "row-1");
        char last = sealed.charAt(10);
        String changed = sealed.substring(0, 10) + (last == 'A' ? 'B' : 'A') + sealed.substring(11);

        assertThatThrownBy(() -> vault.open(sealed, "row-2")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> vault.open(changed, "row-1")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aNewKeyStillOpensWhatTheOldOneSealed() {
        String old = new TokenVault(FIRST).seal("a token", "row-1");
        TokenVault rotated = new TokenVault(SECOND + "," + FIRST);

        assertThat(rotated.open(old, "row-1")).isEqualTo("a token");
        assertThat(rotated.seal("a token", "row-1")).startsWith("b:");
        assertThatThrownBy(() -> new TokenVault(SECOND).open(old, "row-1")).hasMessageContaining("missing");
    }

    @Test
    void isNotReadyWithoutAKeyAndNeverRepeatsABadOne() {
        assertThat(new TokenVault("").ready()).isFalse();
        assertThat(new TokenVault(FIRST).ready()).isTrue();
        assertThatThrownBy(() -> new TokenVault("a:c2VjcmV0")).hasMessageNotContaining("c2VjcmV0");
        assertThatThrownBy(() -> new TokenVault("just-a-value")).hasMessageNotContaining("just-a-value");
    }
}
