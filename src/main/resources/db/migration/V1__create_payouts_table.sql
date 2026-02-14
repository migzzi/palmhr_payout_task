CREATE TYPE payout_status AS ENUM ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED');

CREATE TABLE payouts (
    id                UUID            PRIMARY KEY DEFAULT gen_random_uuid(),
    idempotency_key   VARCHAR(255)    NOT NULL,
    client_id         VARCHAR(255)    NOT NULL,
    recipient_id      VARCHAR(255)    NOT NULL,
    amount            NUMERIC(19, 4)  NOT NULL CHECK (amount > 0),
    currency          CHAR(3)         NOT NULL,
    status            payout_status   NOT NULL DEFAULT 'PENDING',
    reference         VARCHAR(512),
    metadata          JSONB,
    created_at        TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ     NOT NULL DEFAULT NOW(),

    -- -------------------------------------------------------------------------
    -- IDEMPOTENCY CONSTRAINT
    -- A single (client_id, idempotency_key) pair may only ever produce ONE row.
    -- Concurrent INSERTs with the same pair will raise a unique_violation (23505),
    --which the application layer catches and uses to return the existing record.
    -- -------------------------------------------------------------------------
    CONSTRAINT uq_payouts_client_idempotency_key
        UNIQUE (client_id, idempotency_key)
);
