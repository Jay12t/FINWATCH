CREATE TABLE tenants
(
    id         BINARY(16)   NOT NULL,
    name       VARCHAR(120) NOT NULL,
    status     VARCHAR(16)  NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_tenants PRIMARY KEY (id),
    CONSTRAINT chk_tenants_status CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);
