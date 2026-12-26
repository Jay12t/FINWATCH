package com.finwatch.connection.domain;

public enum ConnectionStatus {
    /** Waiting for the person to approve at their institution. */
    PENDING,
    ACTIVE,
    /** The permission ended, so the person has to approve again. */
    NEEDS_RECONNECTING,
    DISCONNECTED
}
