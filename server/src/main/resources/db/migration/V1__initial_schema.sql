CREATE TABLE users (
    id UUID PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    name VARCHAR(150) NOT NULL,
    password VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_users_email UNIQUE (email)
);

CREATE TABLE accounts (
    id UUID PRIMARY KEY,
    fk_user_id UUID NOT NULL,
    balance BIGINT NOT NULL,
    version BIGINT NOT NULL,
    CONSTRAINT uq_accounts_user UNIQUE (fk_user_id),
    CONSTRAINT fk_accounts_user FOREIGN KEY (fk_user_id) REFERENCES users (id),
    CONSTRAINT ck_accounts_balance_non_negative CHECK (balance >= 0)
);

CREATE TABLE ledger_transactions (
    id UUID PRIMARY KEY,
    fk_payer_account_id UUID NOT NULL,
    fk_payee_account_id UUID NOT NULL,
    amount BIGINT NOT NULL,
    payer_balance_before BIGINT NOT NULL,
    payer_balance_after BIGINT NOT NULL,
    payee_balance_before BIGINT NOT NULL,
    payee_balance_after BIGINT NOT NULL,
    type VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_ledger_payer_account FOREIGN KEY (fk_payer_account_id) REFERENCES accounts (id),
    CONSTRAINT fk_ledger_payee_account FOREIGN KEY (fk_payee_account_id) REFERENCES accounts (id),
    CONSTRAINT ck_ledger_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_ledger_payer_balance_before_non_negative CHECK (payer_balance_before >= 0),
    CONSTRAINT ck_ledger_payer_balance_after_non_negative CHECK (payer_balance_after >= 0),
    CONSTRAINT ck_ledger_payee_balance_before_non_negative CHECK (payee_balance_before >= 0),
    CONSTRAINT ck_ledger_payee_balance_after_non_negative CHECK (payee_balance_after >= 0),
    CONSTRAINT ledger_transactions_type_check CHECK (type IN ('TRANSFER', 'DEPOSIT', 'WITHDRAWAL', 'REVERSAL')),
    CONSTRAINT ledger_transactions_status_check CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED', 'REVERSED'))
);
CREATE INDEX idx_ledger_payer_account_created_at
    ON ledger_transactions (fk_payer_account_id, created_at);
CREATE INDEX idx_ledger_payee_account_created_at
    ON ledger_transactions (fk_payee_account_id, created_at);

CREATE TABLE payment_requests (
    id UUID PRIMARY KEY,
    value BIGINT NOT NULL,
    fk_account_id UUID NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_payment_requests_account FOREIGN KEY (fk_account_id) REFERENCES accounts (id),
    CONSTRAINT ck_payment_requests_value_positive CHECK (value > 0),
    CONSTRAINT ck_payment_requests_expires_after_created CHECK (expires_at > created_at)
);
CREATE INDEX idx_payment_requests_user_id ON payment_requests (fk_account_id);
CREATE INDEX idx_payment_requests_expires_at ON payment_requests (expires_at);

CREATE TABLE processed_events (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL,
    event_type VARCHAR(120) NOT NULL,
    aggregate_id UUID NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_processed_events_event_id UNIQUE (event_id)
);
CREATE INDEX idx_processed_events_event_id ON processed_events (event_id);
CREATE INDEX idx_processed_events_processed_at ON processed_events (processed_at);

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL,
    event_type VARCHAR(120) NOT NULL,
    aggregate_id UUID NOT NULL,
    exchange VARCHAR(180) NOT NULL,
    routing_key VARCHAR(180) NOT NULL,
    payload TEXT NOT NULL,
    status VARCHAR(30) NOT NULL,
    attempts INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_outbox_event_id UNIQUE (event_id),
    CONSTRAINT outbox_events_status_check CHECK (status IN ('PENDING', 'PROCESSING', 'PUBLISHED'))
);
CREATE INDEX idx_outbox_status_next_attempt ON outbox_events (status, next_attempt_at);
CREATE INDEX idx_outbox_created_at ON outbox_events (created_at);
CREATE INDEX idx_outbox_event_id ON outbox_events (event_id);

CREATE TABLE fraud_model_versions (
    model_version VARCHAR(160) PRIMARY KEY,
    algorithm VARCHAR(64) NOT NULL,
    feature_schema_version INTEGER NOT NULL,
    feature_names JSONB NOT NULL,
    artifact JSONB NOT NULL,
    artifact_payload TEXT NOT NULL,
    checksum VARCHAR(64) NOT NULL,
    provenance JSONB NOT NULL,
    active BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    promoted_at TIMESTAMPTZ,
    CONSTRAINT ck_fraud_model_feature_schema_positive CHECK (feature_schema_version > 0),
    CONSTRAINT ck_fraud_model_checksum_hex CHECK (checksum ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_fraud_model_payload_matches_json CHECK (artifact_payload::jsonb = artifact)
);
CREATE UNIQUE INDEX uq_fraud_model_single_active
    ON fraud_model_versions (active) WHERE active;

CREATE VIEW fraud_active_model AS
    SELECT model_version, algorithm, feature_schema_version, feature_names, artifact_payload, checksum
      FROM fraud_model_versions WHERE active;

CREATE TABLE fraud_model_promotion_audit (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    model_version VARCHAR(160) NOT NULL REFERENCES fraud_model_versions (model_version),
    previous_model_version VARCHAR(160),
    actor VARCHAR(255) NOT NULL,
    reason TEXT NOT NULL,
    promoted_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE fraud_transfer_requests (
    id UUID PRIMARY KEY,
    payer_user_id UUID NOT NULL REFERENCES users (id),
    payer_account_id UUID NOT NULL REFERENCES accounts (id),
    payee_account_id UUID NOT NULL REFERENCES accounts (id),
    amount BIGINT NOT NULL CHECK (amount > 0),
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    model_version VARCHAR(160),
    fraud_score DOUBLE PRECISION,
    review_threshold DOUBLE PRECISION,
    reason_codes TEXT NOT NULL DEFAULT '[]',
    CONSTRAINT ck_fraud_transfer_request_distinct_accounts CHECK (payer_account_id <> payee_account_id),
    CONSTRAINT ck_fraud_transfer_request_status CHECK (status IN (
        'PENDING_EVALUATION', 'UNDER_REVIEW', 'REJECTED', 'COMPLETED', 'TECHNICAL_FAILURE'
    )),
    CONSTRAINT ck_fraud_transfer_score_range CHECK (fraud_score IS NULL OR fraud_score BETWEEN 0 AND 1),
    CONSTRAINT ck_fraud_transfer_threshold_range CHECK (review_threshold IS NULL OR review_threshold BETWEEN 0 AND 1)
);
CREATE INDEX idx_fraud_transfer_payer_created
    ON fraud_transfer_requests (payer_user_id, created_at, id);
CREATE INDEX idx_fraud_transfer_payer_history
    ON fraud_transfer_requests (payer_account_id, created_at);

CREATE OR REPLACE FUNCTION promote_fraud_model(candidate_version VARCHAR, promotion_actor VARCHAR, promotion_reason TEXT)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    old_version VARCHAR(160);
BEGIN
    IF promotion_actor IS NULL OR btrim(promotion_actor) = '' THEN
        RAISE EXCEPTION 'promotion actor is required';
    END IF;
    IF promotion_reason IS NULL OR btrim(promotion_reason) = '' THEN
        RAISE EXCEPTION 'promotion reason is required';
    END IF;
    SELECT model_version INTO old_version
      FROM fraud_model_versions WHERE active FOR UPDATE;
    PERFORM 1 FROM fraud_model_versions WHERE model_version = candidate_version FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'candidate model % does not exist', candidate_version;
    END IF;
    UPDATE fraud_model_versions SET active = FALSE WHERE active;
    UPDATE fraud_model_versions SET active = TRUE, promoted_at = now()
      WHERE model_version = candidate_version;
    INSERT INTO fraud_model_promotion_audit(model_version, previous_model_version, actor, reason)
      VALUES (candidate_version, old_version, promotion_actor, promotion_reason);
END;
$$;

REVOKE ALL ON FUNCTION promote_fraud_model(VARCHAR, VARCHAR, TEXT) FROM PUBLIC;

-- Seed historical attempt state from completed transfers already present in
-- the financial ledger. This is a no-op on a fresh database and does not
-- require any legacy table because the full ledger schema is created above.
INSERT INTO fraud_transfer_requests (
    id, payer_user_id, payer_account_id, payee_account_id, amount, status, created_at, updated_at, reason_codes
)
SELECT ledger_tx.id, payer.fk_user_id, ledger_tx.fk_payer_account_id,
       ledger_tx.fk_payee_account_id, ledger_tx.amount, 'COMPLETED',
       ledger_tx.created_at, ledger_tx.created_at, '["LEGACY_SETTLED_TRANSFER"]'
  FROM ledger_transactions ledger_tx
  JOIN accounts payer ON payer.id = ledger_tx.fk_payer_account_id
 WHERE ledger_tx.type = 'TRANSFER' AND ledger_tx.status = 'COMPLETED'
ON CONFLICT (id) DO NOTHING;
