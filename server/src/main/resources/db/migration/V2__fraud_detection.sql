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
    model_version VARCHAR(160) NOT NULL REFERENCES fraud_model_versions(model_version),
    previous_model_version VARCHAR(160),
    actor VARCHAR(255) NOT NULL,
    reason TEXT NOT NULL,
    promoted_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE fraud_transfer_requests (
    id UUID PRIMARY KEY,
    payer_user_id UUID NOT NULL,
    payer_account_id UUID NOT NULL,
    payee_account_id UUID NOT NULL,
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

DO $$
BEGIN
    -- Seed the attempt history with previously settled transfers when the
    -- legacy financial tables already exist. New attempts are persisted directly.
    IF to_regclass('public.ledger_transactions') IS NOT NULL AND to_regclass('public.accounts') IS NOT NULL THEN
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
    END IF;
    IF to_regclass('public.users') IS NOT NULL THEN
        ALTER TABLE fraud_transfer_requests
            ADD CONSTRAINT fk_fraud_transfer_payer_user FOREIGN KEY (payer_user_id) REFERENCES users(id);
    END IF;
    IF to_regclass('public.accounts') IS NOT NULL THEN
        ALTER TABLE fraud_transfer_requests
            ADD CONSTRAINT fk_fraud_transfer_payer_account FOREIGN KEY (payer_account_id) REFERENCES accounts(id);
        ALTER TABLE fraud_transfer_requests
            ADD CONSTRAINT fk_fraud_transfer_payee_account FOREIGN KEY (payee_account_id) REFERENCES accounts(id);
    END IF;
END;
$$;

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
