ALTER TABLE users
    ADD COLUMN date_of_birth DATE NULL,
    ADD COLUMN terms_accepted_at TIMESTAMP(6) NULL,
    ADD COLUMN terms_version VARCHAR(80) NULL,
    ADD COLUMN privacy_accepted_at TIMESTAMP(6) NULL,
    ADD COLUMN privacy_version VARCHAR(80) NULL,
    ADD COLUMN country_code CHAR(2) NULL,
    ADD COLUMN profile_completed_at TIMESTAMP(6) NULL,
    ADD COLUMN identity_verification_status VARCHAR(24) NOT NULL DEFAULT 'NOT_STARTED',
    ADD CONSTRAINT chk_users_identity_verification_status
        CHECK (identity_verification_status IN ('NOT_STARTED', 'PENDING', 'VERIFIED', 'REJECTED'));

ALTER TABLE password_reset_tokens
    ADD COLUMN attempt_count TINYINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_password_reset_attempt_count CHECK (attempt_count BETWEEN 0 AND 5);

CREATE TABLE email_verification_codes
(
    id             BINARY(16)   NOT NULL,
    user_id        BINARY(16)   NOT NULL,
    code_hash      VARCHAR(60)  NOT NULL,
    expires_at     TIMESTAMP(6) NOT NULL,
    attempt_count  TINYINT      NOT NULL DEFAULT 0,
    consumed_at    TIMESTAMP(6) NULL,
    created_at     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_email_verification_codes PRIMARY KEY (id),
    CONSTRAINT fk_email_verification_codes_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_email_verification_code_attempt_count CHECK (attempt_count BETWEEN 0 AND 3)
);

CREATE INDEX ix_email_verification_codes_user_created
    ON email_verification_codes (user_id, created_at);

CREATE TABLE user_security_questions
(
    user_id       BINARY(16)   NOT NULL,
    question_id   VARCHAR(48)  NOT NULL,
    answer_hash   VARCHAR(60)  NOT NULL,
    created_at    TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at    TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                               ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_user_security_questions PRIMARY KEY (user_id),
    CONSTRAINT fk_user_security_questions_user FOREIGN KEY (user_id) REFERENCES users (id)
);
