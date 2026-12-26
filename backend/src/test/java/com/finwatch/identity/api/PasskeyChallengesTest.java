package com.finwatch.identity.api;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PasskeyChallengesTest {
    private static final Instant START = Instant.parse("2026-12-26T10:00:00Z");

    private final Clock clock = mock(Clock.class);
    private final PasskeyChallenges challenges = new PasskeyChallenges(clock);
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @Test
    void aChallengeEndsAfterFiveMinutesAndIsThenForgotten() {
        when(clock.instant()).thenReturn(START);
        challenges.remember(request, "challenge");
        when(clock.instant()).thenReturn(START.plus(PasskeyChallenges.LIFETIME));
        assertThat(challenges.take(request, String.class)).isEmpty();
        when(clock.instant()).thenReturn(START);
        assertThat(challenges.take(request, String.class)).isEmpty();
    }

    @Test
    void onlyOneOfManySimultaneousAnswersGetsTheChallenge() {
        when(clock.instant()).thenReturn(START);
        challenges.remember(request, "challenge");
        List<Optional<String>> taken = IntStream.range(0, 200).parallel()
                .mapToObj(ignored -> challenges.take(request, String.class)).toList();
        assertThat(taken.stream().filter(Optional::isPresent)).hasSize(1);
    }

    @Test
    void aSignInChallengeCannotBeUsedToRegister() {
        when(clock.instant()).thenReturn(START);
        challenges.remember(request, 1);
        assertThat(challenges.take(request, String.class)).isEmpty();
        assertThat(challenges.take(request, Integer.class)).contains(1);
    }
}
