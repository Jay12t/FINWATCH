package com.finwatch.identity.application;

import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RegistrationGateTest {
    private final JdbcIdentityRepository repository = mock(JdbcIdentityRepository.class);

    @Test
    void anyoneMayJoinWithoutACodeOrWithTheWordOpen() {
        for (String open : new String[] {"", "  ", "open", "OPEN"}) {
            RegistrationGate gate = new RegistrationGate(repository, open, 0);
            assertThat(gate.invitationRequired()).isFalse();
            assertThatCode(() -> gate.check(null)).doesNotThrowAnyException();
        }
    }

    @Test
    void theCodeIsNeededButSpacesAndCapitalsDoNotMatter() {
        RegistrationGate gate = new RegistrationGate(repository, "Kente-Star-42", 0);
        assertThat(gate.invitationRequired()).isTrue();
        assertThatCode(() -> gate.check(" kente-star-42 ")).doesNotThrowAnyException();
        for (String wrong : new String[] {null, "", "open", "kente-star-4", "kente-star-421"}) {
            assertThatThrownBy(() -> gate.check(wrong)).isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("400").hasMessageContaining("invitation code is not right");
        }
    }

    @Test
    void nobodyJoinsOnceItIsFullAndOnlyPeopleWithTheCodeAreTold() {
        RegistrationGate gate = new RegistrationGate(repository, "kente-star-42", 10);
        assertThatThrownBy(() -> gate.check("wrong-code-1")).hasMessageContaining("400");
        verifyNoInteractions(repository);

        when(repository.countPeople()).thenReturn(9);
        assertThatCode(() -> gate.check("kente-star-42")).doesNotThrowAnyException();
        when(repository.countPeople()).thenReturn(10);
        assertThatThrownBy(() -> gate.check("kente-star-42")).hasMessageContaining("409").hasMessageContaining("full");
    }

    @Test
    void aCodeThatIsEasyToGuessIsRefusedAtTheStart() {
        assertThatThrownBy(() -> new RegistrationGate(repository, "kob4", 10))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("at least 5")
                .hasMessageNotContaining("KOB4");
        assertThat(new RegistrationGate(repository, "kob42", 10).invitationRequired()).isTrue();
    }
}
