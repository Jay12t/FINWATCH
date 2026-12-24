package com.finwatch.identity.application;

public interface EmailDelivery {
    void sendVerification(String email, String token);

    void sendPasswordReset(String email, String token);
}
