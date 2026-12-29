-- Databases that already ran V2 may have received the financial tables from
-- Hibernate. Fresh V1 databases already have these definitions. IF NOT EXISTS
-- fills in tables that were absent when V2 originally ran without rewriting
-- existing legacy data.
CREATE TABLE IF NOT EXISTS users (
    id UUID PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    name VARCHAR(150) NOT NULL,
    password VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_users_email UNIQUE (email)
);

CREATE TABLE IF NOT EXISTS accounts (
    id UUID PRIMARY KEY,
    fk_user_id UUID NOT NULL,
    balance BIGINT NOT NULL,
    version BIGINT NOT NULL,
    CONSTRAINT uq_accounts_user UNIQUE (fk_user_id),
    CONSTRAINT fk_accounts_user FOREIGN KEY (fk_user_id) REFERENCES users (id),
    CONSTRAINT ck_accounts_balance_non_negative CHECK (balance >= 0)
);

CREATE TABLE IF NOT EXISTS ledger_transactions (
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

CREATE TABLE IF NOT EXISTS payment_requests (
    id UUID PRIMARY KEY,
    value BIGINT NOT NULL,
    fk_account_id UUID NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_payment_requests_account FOREIGN KEY (fk_account_id) REFERENCES accounts (id),
    CONSTRAINT ck_payment_requests_value_positive CHECK (value > 0),
    CONSTRAINT ck_payment_requests_expires_after_created CHECK (expires_at > created_at)
);

CREATE TABLE IF NOT EXISTS processed_events (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL,
    event_type VARCHAR(120) NOT NULL,
    aggregate_id UUID NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_processed_events_event_id UNIQUE (event_id)
);

CREATE TABLE IF NOT EXISTS outbox_events (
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

CREATE INDEX IF NOT EXISTS idx_ledger_payer_account_created_at
    ON ledger_transactions (fk_payer_account_id, created_at);
CREATE INDEX IF NOT EXISTS idx_ledger_payee_account_created_at
    ON ledger_transactions (fk_payee_account_id, created_at);
CREATE INDEX IF NOT EXISTS idx_payment_requests_user_id ON payment_requests (fk_account_id);
CREATE INDEX IF NOT EXISTS idx_payment_requests_expires_at ON payment_requests (expires_at);
CREATE INDEX IF NOT EXISTS idx_processed_events_event_id ON processed_events (event_id);
CREATE INDEX IF NOT EXISTS idx_processed_events_processed_at ON processed_events (processed_at);
CREATE INDEX IF NOT EXISTS idx_outbox_status_next_attempt ON outbox_events (status, next_attempt_at);
CREATE INDEX IF NOT EXISTS idx_outbox_created_at ON outbox_events (created_at);
CREATE INDEX IF NOT EXISTS idx_outbox_event_id ON outbox_events (event_id);

-- Re-run the backfill after the full legacy schema is present. V2 already
-- performs this insert where possible; the event id makes this replay safe.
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

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint constraint_row
         WHERE constraint_row.conrelid = 'fraud_transfer_requests'::regclass
           AND constraint_row.contype = 'f'
           AND constraint_row.confrelid = 'users'::regclass
           AND constraint_row.conkey = ARRAY[
               (SELECT attnum FROM pg_attribute
                 WHERE attrelid = 'fraud_transfer_requests'::regclass
                   AND attname = 'payer_user_id')
           ]::smallint[]
    ) THEN
        ALTER TABLE fraud_transfer_requests
            ADD CONSTRAINT fraud_transfer_requests_payer_user_id_fkey
            FOREIGN KEY (payer_user_id) REFERENCES users (id);
    END IF;
    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint constraint_row
         WHERE constraint_row.conrelid = 'fraud_transfer_requests'::regclass
           AND constraint_row.contype = 'f'
           AND constraint_row.confrelid = 'accounts'::regclass
           AND constraint_row.conkey = ARRAY[
               (SELECT attnum FROM pg_attribute
                 WHERE attrelid = 'fraud_transfer_requests'::regclass
                   AND attname = 'payer_account_id')
           ]::smallint[]
    ) THEN
        ALTER TABLE fraud_transfer_requests
            ADD CONSTRAINT fraud_transfer_requests_payer_account_id_fkey
            FOREIGN KEY (payer_account_id) REFERENCES accounts (id);
    END IF;
    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint constraint_row
         WHERE constraint_row.conrelid = 'fraud_transfer_requests'::regclass
           AND constraint_row.contype = 'f'
           AND constraint_row.confrelid = 'accounts'::regclass
           AND constraint_row.conkey = ARRAY[
               (SELECT attnum FROM pg_attribute
                 WHERE attrelid = 'fraud_transfer_requests'::regclass
                   AND attname = 'payee_account_id')
           ]::smallint[]
    ) THEN
        ALTER TABLE fraud_transfer_requests
            ADD CONSTRAINT fraud_transfer_requests_payee_account_id_fkey
            FOREIGN KEY (payee_account_id) REFERENCES accounts (id);
    END IF;
END;
$$;
