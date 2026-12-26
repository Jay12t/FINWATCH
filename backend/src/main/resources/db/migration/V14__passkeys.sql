-- One row for each passkey a person has registered. Only public keys are kept: the private key and
-- the face, fingerprint or PIN stay on the person's device.
CREATE TABLE passkeys
(
    id                 BINARY(16)      NOT NULL,
    user_id            BINARY(16)      NOT NULL,
    credential_id      VARBINARY(1023) NOT NULL,
    public_key         VARBINARY(2048) NOT NULL,
    attestation_object BLOB            NOT NULL,
    signature_count    BIGINT UNSIGNED NOT NULL,
    transports         VARCHAR(120)    NOT NULL,
    backup_eligible    BOOLEAN         NOT NULL,
    backup_state       BOOLEAN         NOT NULL,
    name               VARCHAR(60)     NOT NULL,
    created_at         TIMESTAMP(6)    NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    last_used_at       TIMESTAMP(6)    NULL,
    CONSTRAINT pk_passkeys PRIMARY KEY (id),
    CONSTRAINT uq_passkeys_credential UNIQUE (credential_id),
    CONSTRAINT fk_passkeys_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX ix_passkeys_user ON passkeys (user_id, created_at);
