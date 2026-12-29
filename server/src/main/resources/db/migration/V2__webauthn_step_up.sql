ALTER TABLE fraud_transfer_requests
    DROP CONSTRAINT ck_fraud_transfer_request_status;

ALTER TABLE fraud_transfer_requests
    ADD CONSTRAINT ck_fraud_transfer_request_status CHECK (status IN (
        'PENDING_EVALUATION', 'UNDER_REVIEW', 'AUTHORIZED_FOR_SETTLEMENT',
        'REJECTED', 'COMPLETED', 'TECHNICAL_FAILURE'
    ));
CREATE INDEX idx_fraud_transfer_payer_status_created
    ON fraud_transfer_requests (payer_user_id, status, created_at DESC);

CREATE TABLE webauthn_credentials (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id),
    credential_id BYTEA NOT NULL UNIQUE,
    public_key_cose BYTEA NOT NULL,
    user_handle BYTEA NOT NULL,
    signature_count BIGINT NOT NULL DEFAULT 0,
    transports JSONB NOT NULL DEFAULT '[]'::jsonb,
    backup_eligible BOOLEAN NOT NULL DEFAULT FALSE,
    backed_up BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_used_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT ck_webauthn_signature_count_non_negative CHECK (signature_count >= 0)
);
CREATE INDEX idx_webauthn_credentials_user_active
    ON webauthn_credentials (user_id, created_at DESC) WHERE revoked_at IS NULL;

CREATE TABLE webauthn_challenges (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id),
    purpose VARCHAR(24) NOT NULL,
    request_id UUID REFERENCES fraud_transfer_requests (id),
    transfer_fingerprint BYTEA,
    challenge BYTEA NOT NULL UNIQUE,
    request_options_json TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    CONSTRAINT ck_webauthn_challenge_purpose CHECK (purpose IN ('REGISTRATION', 'TRANSFER_AUTHORIZATION')),
    CONSTRAINT ck_webauthn_challenge_request_binding CHECK (
        (purpose = 'REGISTRATION' AND request_id IS NULL AND transfer_fingerprint IS NULL) OR
        (purpose = 'TRANSFER_AUTHORIZATION' AND request_id IS NOT NULL AND transfer_fingerprint IS NOT NULL)
    ),
    CONSTRAINT ck_webauthn_challenge_expiration CHECK (expires_at > created_at)
);
CREATE INDEX idx_webauthn_challenges_user_expiry ON webauthn_challenges (user_id, expires_at);
CREATE INDEX idx_webauthn_challenges_request ON webauthn_challenges (request_id) WHERE request_id IS NOT NULL;

CREATE TABLE webauthn_authorization_audit (
    id UUID PRIMARY KEY,
    request_id UUID NOT NULL REFERENCES fraud_transfer_requests (id),
    payer_user_id UUID NOT NULL REFERENCES users (id),
    credential_id UUID NOT NULL REFERENCES webauthn_credentials (id),
    challenge_id UUID NOT NULL UNIQUE REFERENCES webauthn_challenges (id),
    transfer_fingerprint BYTEA NOT NULL,
    authorization_reason VARCHAR(80) NOT NULL,
    authorized_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_webauthn_authorization_request ON webauthn_authorization_audit (request_id, authorized_at DESC);
