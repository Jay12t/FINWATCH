-- Permission a person gives for one purpose, at one provider, limited to named scopes and an end date.
-- Nothing here holds an identity document, a document number or a banking credential.
CREATE TABLE consents
(
    id             BINARY(16)   NOT NULL,
    tenant_id      BINARY(16)   NOT NULL,
    user_id        BINARY(16)   NOT NULL,
    provider_code  VARCHAR(40)  NOT NULL,
    purpose        VARCHAR(32)  NOT NULL,
    policy_version VARCHAR(32)  NOT NULL,
    status         VARCHAR(12)  NOT NULL DEFAULT 'ACTIVE',
    granted_at     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_at     TIMESTAMP(6) NOT NULL,
    revoked_at     TIMESTAMP(6) NULL,
    -- 1 while active and NULL afterwards, so the unique key below allows one active consent and any
    -- number of ended ones.
    active_marker  TINYINT GENERATED ALWAYS AS (IF(status = 'ACTIVE', 1, NULL)) STORED,
    CONSTRAINT pk_consents PRIMARY KEY (id),
    CONSTRAINT uq_consents_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_consents_one_active UNIQUE (tenant_id, user_id, provider_code, purpose, active_marker),
    CONSTRAINT fk_consents_membership FOREIGN KEY (tenant_id, user_id)
        REFERENCES tenant_memberships (tenant_id, user_id),
    CONSTRAINT fk_consents_provider FOREIGN KEY (provider_code) REFERENCES integration_providers (code),
    CONSTRAINT chk_consents_purpose CHECK (purpose IN ('IDENTITY_VERIFICATION', 'FINANCIAL_DATA_ACCESS')),
    CONSTRAINT chk_consents_policy_version CHECK (CHAR_LENGTH(TRIM(policy_version)) > 0),
    CONSTRAINT chk_consents_status CHECK (status IN ('ACTIVE', 'REVOKED', 'EXPIRED')),
    CONSTRAINT chk_consents_expiry CHECK (expires_at > granted_at),
    CONSTRAINT chk_consents_revoked_at CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL))
);

CREATE INDEX ix_consents_user_granted ON consents (tenant_id, user_id, granted_at);

CREATE TABLE consent_scopes
(
    tenant_id  BINARY(16)  NOT NULL,
    consent_id BINARY(16)  NOT NULL,
    scope      VARCHAR(32) NOT NULL,
    CONSTRAINT pk_consent_scopes PRIMARY KEY (tenant_id, consent_id, scope),
    CONSTRAINT fk_consent_scopes_consent FOREIGN KEY (tenant_id, consent_id) REFERENCES consents (tenant_id, id),
    CONSTRAINT chk_consent_scopes_scope CHECK (
        scope IN ('VERIFY_IDENTITY', 'READ_ACCOUNTS', 'READ_BALANCES', 'READ_TRANSACTIONS'))
);

CREATE TABLE consent_events
(
    id         BINARY(16)   NOT NULL,
    tenant_id  BINARY(16)   NOT NULL,
    consent_id BINARY(16)   NOT NULL,
    actor_id   BINARY(16)   NOT NULL,
    event_type VARCHAR(12)  NOT NULL,
    details    JSON         NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_consent_events PRIMARY KEY (id),
    -- Each of these happens to a consent at most once.
    CONSTRAINT uq_consent_events_once UNIQUE (tenant_id, consent_id, event_type),
    CONSTRAINT fk_consent_events_consent FOREIGN KEY (tenant_id, consent_id) REFERENCES consents (tenant_id, id),
    CONSTRAINT fk_consent_events_actor FOREIGN KEY (tenant_id, actor_id)
        REFERENCES tenant_memberships (tenant_id, user_id),
    CONSTRAINT chk_consent_events_type CHECK (event_type IN ('GRANTED', 'REVOKED', 'EXPIRED'))
);

DELIMITER //

CREATE TRIGGER trg_consents_insert_active_only
BEFORE INSERT ON consents
FOR EACH ROW
BEGIN
    IF NEW.status <> 'ACTIVE' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'A consent must start as active';
    END IF;
END//

-- A consent can only end, once. What was agreed to never changes.
CREATE TRIGGER trg_consents_only_end
BEFORE UPDATE ON consents
FOR EACH ROW
BEGIN
    IF OLD.status <> 'ACTIVE'
        OR NEW.status NOT IN ('REVOKED', 'EXPIRED')
        OR NOT (NEW.id <=> OLD.id)
        OR NOT (NEW.tenant_id <=> OLD.tenant_id)
        OR NOT (NEW.user_id <=> OLD.user_id)
        OR NOT (NEW.provider_code <=> OLD.provider_code)
        OR NOT (NEW.purpose <=> OLD.purpose)
        OR NOT (NEW.policy_version <=> OLD.policy_version)
        OR NOT (NEW.granted_at <=> OLD.granted_at)
        OR NOT (NEW.expires_at <=> OLD.expires_at) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'A consent can only be revoked or expire';
    END IF;
    IF NEW.status = 'EXPIRED' AND OLD.expires_at > CURRENT_TIMESTAMP(6) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'This consent has not expired';
    END IF;
END//

-- The guards against deletion step aside only when a person deletes their FINWATCH account (V10).
CREATE TRIGGER trg_consents_no_delete
BEFORE DELETE ON consents
FOR EACH ROW
BEGIN
    IF NOT (OLD.tenant_id <=> @finwatch_erasing_tenant) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Consents are kept as history';
    END IF;
END//

-- Scopes are written before the GRANTED event, which then closes the list.
CREATE TRIGGER trg_consent_scopes_match_purpose
BEFORE INSERT ON consent_scopes
FOR EACH ROW
BEGIN
    DECLARE consent_purpose VARCHAR(32);
    IF EXISTS (SELECT 1 FROM consent_events
               WHERE tenant_id = NEW.tenant_id AND consent_id = NEW.consent_id) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Scopes cannot be added to a granted consent';
    END IF;
    SELECT purpose INTO consent_purpose FROM consents
    WHERE tenant_id = NEW.tenant_id AND id = NEW.consent_id;
    IF (consent_purpose = 'IDENTITY_VERIFICATION') <> (NEW.scope = 'VERIFY_IDENTITY') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'This scope does not belong to the consent purpose';
    END IF;
END//

CREATE TRIGGER trg_consent_scopes_no_update
BEFORE UPDATE ON consent_scopes
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Consent scopes cannot change';
END//

CREATE TRIGGER trg_consent_scopes_no_delete
BEFORE DELETE ON consent_scopes
FOR EACH ROW
BEGIN
    IF NOT (OLD.tenant_id <=> @finwatch_erasing_tenant) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Consent scopes cannot change';
    END IF;
END//

CREATE TRIGGER trg_consent_events_no_update
BEFORE UPDATE ON consent_events
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Consent events are append-only';
END//

CREATE TRIGGER trg_consent_events_no_delete
BEFORE DELETE ON consent_events
FOR EACH ROW
BEGIN
    IF NOT (OLD.tenant_id <=> @finwatch_erasing_tenant) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Consent events are append-only';
    END IF;
END//

DELIMITER ;
