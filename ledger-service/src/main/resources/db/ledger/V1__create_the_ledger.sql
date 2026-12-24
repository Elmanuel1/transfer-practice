-- Who holds an account is known by the transfer service. The ledger knows the id, and whether it stores a balance.
-- An account of our own is for one currency. A customer has a balance for each currency instead.
CREATE TABLE accounts (
    id       VARCHAR(64) PRIMARY KEY,
    kind     VARCHAR(16) NOT NULL,
    currency CHAR(3),
    CONSTRAINT known_account_kind CHECK (kind IN ('CUSTOMER', 'BANK_CLEARING', 'IN_TRANSIT', 'FEE_INCOME', 'EXCHANGE')),
    CONSTRAINT only_our_own_accounts_have_one_currency CHECK ((kind = 'CUSTOMER') = (currency IS NULL)),
    CONSTRAINT one_id_and_kind UNIQUE (id, kind)
);

-- Each currency of a customer has its own row to lock. The balance of an account of our own is the sum of its entries.
CREATE TABLE balances (
    account_id       VARCHAR(64)    NOT NULL,
    currency         CHAR(3)        NOT NULL,
    starting_balance DECIMAL(19, 3) NOT NULL,
    posted_balance   DECIMAL(19, 3) NOT NULL,
    held_amount      DECIMAL(19, 3) DEFAULT 0 NOT NULL,
    account_kind     VARCHAR(16) GENERATED ALWAYS AS ('CUSTOMER') ${stored},
    CONSTRAINT one_balance_per_account_and_currency PRIMARY KEY (account_id, currency),
    CONSTRAINT held_is_covered CHECK (held_amount >= 0 AND held_amount <= posted_balance),
    CONSTRAINT only_customers_store_a_balance FOREIGN KEY (account_id, account_kind) REFERENCES accounts (id, kind)
);

-- parent_ledger_transaction_id is unique, so a hold is posted or cancelled once, and a post is reversed once. The
-- database works out parent_kind, and the foreign key on it checks that the parent is of the same transfer and the right
-- kind.
CREATE TABLE ledger_transactions (
    id                           VARCHAR(80) PRIMARY KEY,
    transfer_id                  VARCHAR(64) NOT NULL,
    kind                         VARCHAR(16) NOT NULL,
    parent_ledger_transaction_id VARCHAR(80),
    parent_kind                  VARCHAR(16)
        GENERATED ALWAYS AS (CASE WHEN kind IN ('POST', 'CANCEL') THEN 'HOLD' WHEN kind = 'REVERSE' THEN 'POST' END) ${stored},
    created_at                   TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT known_kind CHECK (kind IN ('HOLD', 'POST', 'CANCEL', 'REVERSE', 'MOVE')),
    CONSTRAINT parent_fits_the_kind CHECK ((kind IN ('HOLD', 'MOVE')) = (parent_ledger_transaction_id IS NULL)),
    CONSTRAINT one_child_only UNIQUE (parent_ledger_transaction_id),
    CONSTRAINT one_id_transfer_and_kind UNIQUE (id, transfer_id, kind),
    CONSTRAINT parent_of_the_same_transfer
        FOREIGN KEY (parent_ledger_transaction_id, transfer_id, parent_kind) REFERENCES ledger_transactions (id, transfer_id, kind)
);

CREATE TABLE ledger_entries (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ledger_transaction_id VARCHAR(80)    NOT NULL REFERENCES ledger_transactions (id),
    account_id            VARCHAR(64)    NOT NULL REFERENCES accounts (id),
    amount                DECIMAL(19, 3) NOT NULL CHECK (amount <> 0),
    currency              CHAR(3)        NOT NULL
);

CREATE INDEX ledger_entries_by_account ON ledger_entries (account_id, id);
CREATE INDEX ledger_entries_by_transaction ON ledger_entries (ledger_transaction_id);

-- What the ledger refused for good. A repeat gets the same answer, also when the money has arrived since.
CREATE TABLE refused_transactions (
    id          VARCHAR(80) PRIMARY KEY,
    transfer_id VARCHAR(64) NOT NULL,
    reason      VARCHAR(32) NOT NULL CHECK (reason IN ('INSUFFICIENT_FUNDS', 'CLOSED')),
    created_at  TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);

-- Our own accounts, one for each currency, and for each bank its own clearing accounts.
INSERT INTO accounts (id, kind, currency)
SELECT names.prefix || currencies.code, names.kind, currencies.code
FROM (VALUES ('bank_clearing_PARTNER_', 'BANK_CLEARING'),
             ('bank_clearing_NORTH_', 'BANK_CLEARING'),
             ('in_transit_', 'IN_TRANSIT'),
             ('fee_income_', 'FEE_INCOME'),
             ('exchange_', 'EXCHANGE')) AS names (prefix, kind)
CROSS JOIN (VALUES ('CAD'), ('EUR'), ('JPY'), ('KWD'), ('USD')) AS currencies (code);
