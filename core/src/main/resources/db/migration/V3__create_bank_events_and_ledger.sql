CREATE TABLE bank_events (
    event_id    VARCHAR(255) NOT NULL,
    transfer_id VARCHAR(64)  NOT NULL REFERENCES transfers (id),
    type        VARCHAR(16)  NOT NULL,
    CONSTRAINT one_event_per_id PRIMARY KEY (event_id)
);

-- resolves_id is unique, so a hold is posted or cancelled once, and a post is reversed once.
CREATE TABLE ledger_transactions (
    id          VARCHAR(80) PRIMARY KEY,
    transfer_id VARCHAR(64) NOT NULL REFERENCES transfers (id),
    kind        VARCHAR(16) NOT NULL CHECK (kind IN ('HOLD', 'POST', 'CANCEL', 'REVERSE')),
    resolves_id VARCHAR(80) UNIQUE REFERENCES ledger_transactions (id),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT only_a_hold_resolves_nothing CHECK ((kind = 'HOLD') = (resolves_id IS NULL))
);

CREATE TABLE ledger_entries (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ledger_transaction_id VARCHAR(80) NOT NULL REFERENCES ledger_transactions (id),
    account_id            VARCHAR(64) NOT NULL REFERENCES accounts (id),
    amount                BIGINT      NOT NULL CHECK (amount <> 0),
    currency              CHAR(3)     NOT NULL
);

CREATE INDEX ledger_entries_by_account ON ledger_entries (account_id, id);
CREATE INDEX ledger_entries_by_transaction ON ledger_entries (ledger_transaction_id);
