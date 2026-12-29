CREATE TABLE users (
    id UUID PRIMARY KEY,
    email VARCHAR(255) NOT NULL UNIQUE,
    name VARCHAR(150) NOT NULL,
    password VARCHAR(255) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE accounts (
    id UUID PRIMARY KEY,
    fk_user_id UUID NOT NULL UNIQUE REFERENCES users (id),
    balance BIGINT NOT NULL CHECK (balance >= 0),
    version BIGINT NOT NULL
);

CREATE TABLE ledger_transactions (
    id UUID PRIMARY KEY,
    fk_payer_account_id UUID NOT NULL REFERENCES accounts (id),
    fk_payee_account_id UUID NOT NULL REFERENCES accounts (id),
    amount BIGINT NOT NULL CHECK (amount > 0),
    payer_balance_before BIGINT NOT NULL CHECK (payer_balance_before >= 0),
    payer_balance_after BIGINT NOT NULL CHECK (payer_balance_after >= 0),
    payee_balance_before BIGINT NOT NULL CHECK (payee_balance_before >= 0),
    payee_balance_after BIGINT NOT NULL CHECK (payee_balance_after >= 0),
    type VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE payment_requests (
    id UUID PRIMARY KEY,
    value BIGINT NOT NULL CHECK (value > 0),
    fk_account_id UUID NOT NULL REFERENCES accounts (id),
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CHECK (expires_at > created_at)
);

CREATE TABLE processed_events (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    event_type VARCHAR(120) NOT NULL,
    aggregate_id UUID NOT NULL,
    processed_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    event_type VARCHAR(120) NOT NULL,
    aggregate_id UUID NOT NULL,
    exchange VARCHAR(180) NOT NULL,
    routing_key VARCHAR(180) NOT NULL,
    payload TEXT NOT NULL,
    status VARCHAR(30) NOT NULL,
    attempts INTEGER NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE fraud_transfer_requests (
    id UUID PRIMARY KEY,
    payer_user_id UUID NOT NULL REFERENCES users (id),
    payer_account_id UUID NOT NULL REFERENCES accounts (id),
    payee_account_id UUID NOT NULL REFERENCES accounts (id),
    amount BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    model_version VARCHAR(160),
    fraud_score DOUBLE PRECISION,
    review_threshold DOUBLE PRECISION,
    reason_codes TEXT NOT NULL
);

CREATE TABLE webauthn_credentials (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id),
    credential_id BYTEA NOT NULL UNIQUE,
    public_key_cose BYTEA NOT NULL,
    user_handle BYTEA NOT NULL,
    signature_count BIGINT NOT NULL DEFAULT 0,
    backup_eligible BOOLEAN NOT NULL DEFAULT FALSE,
    backed_up BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_used_at TIMESTAMP WITH TIME ZONE,
    revoked_at TIMESTAMP WITH TIME ZONE
);

CREATE TABLE webauthn_challenges (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id),
    purpose VARCHAR(24) NOT NULL,
    request_id UUID REFERENCES fraud_transfer_requests (id),
    transfer_fingerprint BYTEA,
    challenge BYTEA NOT NULL UNIQUE,
    request_options_json TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    consumed_at TIMESTAMP WITH TIME ZONE
);

CREATE TABLE webauthn_authorization_audit (
    id UUID PRIMARY KEY,
    request_id UUID NOT NULL REFERENCES fraud_transfer_requests (id),
    payer_user_id UUID NOT NULL REFERENCES users (id),
    credential_id UUID NOT NULL REFERENCES webauthn_credentials (id),
    challenge_id UUID NOT NULL UNIQUE REFERENCES webauthn_challenges (id),
    transfer_fingerprint BYTEA NOT NULL,
    authorization_reason VARCHAR(80) NOT NULL,
    authorized_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE fraud_model_versions (
    model_version VARCHAR(160) PRIMARY KEY,
    algorithm VARCHAR(64) NOT NULL,
    feature_schema_version INTEGER NOT NULL,
    feature_names VARCHAR(2000) NOT NULL,
    artifact_payload TEXT NOT NULL,
    checksum VARCHAR(64) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE VIEW fraud_active_model AS
    SELECT model_version, algorithm, feature_schema_version, feature_names, artifact_payload, checksum
      FROM fraud_model_versions WHERE active;
