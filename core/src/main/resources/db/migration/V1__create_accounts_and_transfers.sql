-- A bank clearing account is the other side of customer transfers. Its balance is the sum of its entries, not stored:
-- every transfer would wait for the lock on it.
CREATE TABLE accounts (
    id               VARCHAR(64) PRIMARY KEY,
    kind             VARCHAR(16) NOT NULL DEFAULT 'CUSTOMER' CHECK (kind IN ('CUSTOMER', 'BANK_CLEARING')),
    currency         CHAR(3) NOT NULL,
    starting_balance BIGINT  NOT NULL,
    posted_balance   BIGINT,
    held_amount      BIGINT  NOT NULL DEFAULT 0,
    CONSTRAINT only_customers_store_a_balance CHECK ((kind = 'CUSTOMER') = (posted_balance IS NOT NULL)),
    CONSTRAINT held_is_covered CHECK (held_amount >= 0 AND held_amount <= posted_balance)
);

CREATE TABLE transfers (
    id              VARCHAR(64)  PRIMARY KEY,
    idempotency_key VARCHAR(255) NOT NULL,
    account_id      VARCHAR(64)  NOT NULL REFERENCES accounts (id),
    amount          BIGINT       NOT NULL CHECK (amount > 0),
    currency        CHAR(3)      NOT NULL,
    counterparty    VARCHAR(255) NOT NULL,
    status          VARCHAR(16)  NOT NULL,
    return_received BOOLEAN      NOT NULL,
    CONSTRAINT one_transfer_per_account_and_key UNIQUE (account_id, idempotency_key)
);
