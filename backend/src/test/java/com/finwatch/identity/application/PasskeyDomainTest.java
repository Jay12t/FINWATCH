package com.finwatch.identity.application;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PasskeyDomainTest {
    @Test
    void theDomainComesFromASecureWebsiteAddressOrFallsBackToThisComputer() {
        assertThat(PasskeyService.domain("", "https://app.finwatch.test/")).isEqualTo("app.finwatch.test");
        assertThat(PasskeyService.domain(" finwatch.test ", "https://app.finwatch.test")).isEqualTo("finwatch.test");
        assertThat(PasskeyService.domain("", "http://192.168.1.20:5173")).isEqualTo("localhost");
        assertThat(PasskeyService.domain("", "https://192.168.1.20")).isEqualTo("localhost");
        assertThat(PasskeyService.domain("", "http://finwatch.test")).isEqualTo("localhost");
    }

    @Test
    void onlySecureOriginsOfThatDomainAreAccepted() {
        assertThat(PasskeyService.origins("finwatch.test", "https://app.finwatch.test/",
                "https://finwatch.test, http://finwatch.test,https://notfinwatch.test,http://localhost:5173"))
                .containsExactlyInAnyOrder("https://app.finwatch.test", "https://finwatch.test");
        assertThat(PasskeyService.origins("localhost", "http://192.168.1.20:5173",
                "http://localhost:5173,http://127.0.0.1:5173")).containsExactly("http://localhost:5173");
    }
}
