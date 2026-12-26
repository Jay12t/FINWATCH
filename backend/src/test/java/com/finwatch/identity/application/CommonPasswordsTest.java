package com.finwatch.identity.application;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class CommonPasswordsTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "password", "Password123", "P@ssw0rd!", "passw0rd2026", "12345678", "87654321", "24121990", "0244123456",
            "aaaaaaaa", "abababab", "abcdefgh", "qwertyui", "QWERTY123", "asdfghjkl", "1q2w3e4r", "1qaz2wsx",
            "iloveyou", "i love you 2", "jesus123", "GodIsGood1", "chelsea2025", "ghana1957", "finwatch1", "FINWATCH!!",
            "momo1234", "passpass", "trustno1", "$ecret99", "12345678password"
    })
    void refusesWhatPeopleGuessFirst(String password) {
        assertThat(CommonPasswords.isTooEasy(password)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "mangoriver", "blue mango river 7", "correct-horse-battery", "elevenchars", "twelve-chars",
            "tr4ctor-moon", "kelewele42", "ŋkɔmmɔ dɛdɛ", "839201746520"
    })
    void allowsPasswordsThatAreHardToGuess(String password) {
        assertThat(CommonPasswords.isTooEasy(password, "Ama Example", "ama.k@example.test")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Kwabena1", "kwabena mensah", "MENSAH2026", "kwabenamensah99", "kobby.m77!"})
    void refusesThePersonsOwnNameAndEmail(String password) {
        assertThat(CommonPasswords.isTooEasy(password, "Kwabena Mensah", "kobby.m77@example.test")).isTrue();
    }
}
