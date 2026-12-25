package com.finwatch.identity.application;

public interface EmailDelivery {
    void sendVerification(String email, String code);

    void sendPasswordReset(String email, String token);
}
