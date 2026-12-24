ALTER TABLE tenants
    ADD COLUMN tenant_type VARCHAR(16) NOT NULL DEFAULT 'ENTERPRISE',
    ADD CONSTRAINT chk_tenants_type CHECK (tenant_type IN ('PERSONAL', 'ENTERPRISE'));

CREATE TABLE users
(
    id                 BINARY(16)    NOT NULL,
    email              VARCHAR(254) NOT NULL,
    display_name       VARCHAR(80)  NOT NULL,
    password_hash      VARCHAR(100) NOT NULL,
    status             VARCHAR(24)  NOT NULL,
    email_verified_at  TIMESTAMP(6) NULL,
    created_at         TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                                    ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT chk_users_status CHECK (status IN ('PENDING_VERIFICATION', 'ACTIVE', 'DISABLED'))
);

CREATE TABLE tenant_memberships
(
    id         BINARY(16)   NOT NULL,
    tenant_id  BINARY(16)   NOT NULL,
    user_id    BINARY(16)   NOT NULL,
    role       VARCHAR(24)  NOT NULL,
    status     VARCHAR(16)  NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_tenant_memberships PRIMARY KEY (id),
    CONSTRAINT uq_tenant_memberships_user_tenant UNIQUE (user_id, tenant_id),
    CONSTRAINT fk_memberships_tenant FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_memberships_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_memberships_role CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER')),
    CONSTRAINT chk_memberships_status CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);

CREATE INDEX ix_memberships_tenant_status
    ON tenant_memberships (tenant_id, status);

CREATE TABLE email_verification_tokens
(
    id         BINARY(16)   NOT NULL,
    user_id    BINARY(16)   NOT NULL,
    token_hash BINARY(32)   NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    consumed_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_email_verification_tokens PRIMARY KEY (id),
    CONSTRAINT uq_email_verification_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_email_verification_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX ix_email_verification_user
    ON email_verification_tokens (user_id, expires_at);

CREATE TABLE password_reset_tokens
(
    id         BINARY(16)   NOT NULL,
    user_id    BINARY(16)   NOT NULL,
    token_hash BINARY(32)   NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    consumed_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_password_reset_tokens PRIMARY KEY (id),
    CONSTRAINT uq_password_reset_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_password_reset_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX ix_password_reset_user
    ON password_reset_tokens (user_id, expires_at);
