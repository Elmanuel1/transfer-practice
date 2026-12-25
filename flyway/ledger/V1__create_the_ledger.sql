-- A customer, someone outside who is paid through a bank, or an account of our own. The details of a person are only here,
-- so they can be cleared without a change to what was recorded. The currency is with the money, and not with the account.
CREATE TABLE accounts (
    id             VARCHAR(64) PRIMARY KEY,
    kind           VARCHAR(16) NOT NULL,
    name           VARCHAR(140),
    bank           VARCHAR(140),
    account_number VARCHAR(34),
    CONSTRAINT known_account_kind CHECK (kind IN ('CUSTOMER', 'OUTSIDE', 'OUR_OWN')),
    CONSTRAINT details_fit_the_kind CHECK (CASE kind WHEN 'OUTSIDE' THEN num_nulls(name, bank, account_number) IN (0, 3)
                                                     WHEN 'CUSTOMER' THEN num_nulls(bank, account_number) = 2
                                                     ELSE num_nulls(name, bank, account_number) = 3 END),
    -- The rules about a payment know our own accounts by their id, so nobody else can have such an id.
    CONSTRAINT id_fits_the_kind CHECK (CASE WHEN id IN ('in_transit', 'fee_income', 'exchange') OR id LIKE 'bank\_clearing\_%' THEN kind = 'OUR_OWN'
                                            WHEN id LIKE 'outside\_%' THEN kind = 'OUTSIDE'
                                            ELSE kind = 'CUSTOMER' END),
    -- The name counts too, so a sender never sees the name that someone else gave for the same account.
    CONSTRAINT one_account_for_the_same_details UNIQUE (bank, account_number, name),
    CONSTRAINT one_id_and_kind UNIQUE (id, kind)
);

CREATE SEQUENCE outside_account_number START 901;

-- Each currency of a customer has its own row to lock. The balance of an account of our own is the sum of its entries.
CREATE TABLE balances (
    account_id       VARCHAR(64)    NOT NULL,
    currency         CHAR(3)        NOT NULL,
    starting_balance DECIMAL(19, 3) NOT NULL,
    balance          DECIMAL(19, 3) NOT NULL CHECK (balance >= 0),
    account_kind     VARCHAR(16) GENERATED ALWAYS AS ('CUSTOMER') STORED,
    CONSTRAINT one_balance_per_account_and_currency PRIMARY KEY (account_id, currency),
    CONSTRAINT only_customers_store_a_balance FOREIGN KEY (account_id, account_kind) REFERENCES accounts (id, kind)
);

-- One movement of money. The client id is the id that the product gave it, such as the id of a transfer. The receiver
-- currency is what the receiver gets in the end, so money that waits is delivered in the currency that the sender asked for.
-- The paying bank is the one chosen to pay someone outside, so money that waits is not booked to another bank.
CREATE TABLE ledger_transactions (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product           VARCHAR(16)    NOT NULL,
    client_id         VARCHAR(64)    NOT NULL,
    from_account_id   VARCHAR(64)    NOT NULL REFERENCES accounts (id),
    to_account_id     VARCHAR(64)    NOT NULL REFERENCES accounts (id),
    amount            DECIMAL(19, 3) NOT NULL CHECK (amount > 0),
    currency          CHAR(3)        NOT NULL,
    receiver_currency CHAR(3)        NOT NULL,
    paying_bank       VARCHAR(32),
    created_at        TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT not_to_itself CHECK (from_account_id <> to_account_id),
    CONSTRAINT only_waiting_money_has_a_paying_bank CHECK (paying_bank IS NULL OR to_account_id = 'in_transit'),
    CONSTRAINT one_movement_between_two_accounts UNIQUE (product, client_id, from_account_id, to_account_id)
);

-- A payment takes its money from a customer once, whatever the account it goes to, the sender or the currency.
CREATE UNIQUE INDEX one_charge_for_a_payment ON ledger_transactions (product, client_id)
    WHERE from_account_id NOT IN ('in_transit', 'exchange', 'fee_income')
      AND from_account_id NOT LIKE 'bank\_clearing\_%'
      AND to_account_id <> 'fee_income';

-- Money that waits leaves once: to the receiver, or back to the sender.
CREATE UNIQUE INDEX one_way_out_of_transit ON ledger_transactions (product, client_id) WHERE from_account_id = 'in_transit';

-- The two sides of a transaction: a debit, which is negative, and a credit. The other account is who the money went to or
-- came from in the end, and not the account of our own that it passed through.
CREATE TABLE ledger_entries (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ledger_transaction_id BIGINT         NOT NULL REFERENCES ledger_transactions (id),
    account_id            VARCHAR(64)    NOT NULL REFERENCES accounts (id),
    other_account_id      VARCHAR(64)    NOT NULL REFERENCES accounts (id),
    description           VARCHAR(32)    NOT NULL,
    amount                DECIMAL(19, 3) NOT NULL CHECK (amount <> 0),
    currency              CHAR(3)        NOT NULL,
    created_at            TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT one_entry_for_each_side UNIQUE (ledger_transaction_id, account_id)
);

CREATE INDEX ledger_entries_by_account ON ledger_entries (account_id, id);
CREATE INDEX ledger_entries_by_other_account ON ledger_entries (other_account_id, id);

-- The payments that the ledger refused for good. A repeat gets the same answer, also when the money has arrived since.
CREATE TABLE refused_payments (
    product    VARCHAR(16) NOT NULL,
    client_id  VARCHAR(64) NOT NULL,
    reason     VARCHAR(32) NOT NULL CHECK (reason IN ('INSUFFICIENT_FUNDS', 'CLOSED')),
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT refused_once PRIMARY KEY (product, client_id)
);

INSERT INTO accounts (id, kind)
VALUES ('bank_clearing_PARTNER', 'OUR_OWN'),
       ('bank_clearing_NORTH', 'OUR_OWN'),
       ('in_transit', 'OUR_OWN'),
       ('fee_income', 'OUR_OWN'),
       ('exchange', 'OUR_OWN');
