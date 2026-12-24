ALTER TABLE users
    ADD COLUMN credential_version INT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_users_credential_version CHECK (credential_version >= 0);
