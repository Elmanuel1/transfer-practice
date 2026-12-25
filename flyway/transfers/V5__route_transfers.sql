-- Every transfer starts as a quote. The bank column says how it leaves: through that bank, or, when empty, to another of
-- our accounts. Transfers from before this change had no fee and no conversion.
ALTER TABLE transfers ADD COLUMN bank VARCHAR(32);
ALTER TABLE transfers ADD COLUMN fee BIGINT DEFAULT 0 NOT NULL CHECK (fee >= 0);
ALTER TABLE transfers ADD COLUMN exchange_rate DECIMAL(38, 18) DEFAULT 1 NOT NULL CHECK (exchange_rate > 0);
ALTER TABLE transfers ADD COLUMN received_amount BIGINT CHECK (received_amount > 0);
ALTER TABLE transfers ADD COLUMN received_currency CHAR(3);
ALTER TABLE transfers ADD COLUMN quote_expires_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL;
UPDATE transfers SET bank = 'PARTNER', received_amount = amount, received_currency = currency;
ALTER TABLE transfers ALTER COLUMN received_amount SET NOT NULL;
ALTER TABLE transfers ALTER COLUMN received_currency SET NOT NULL;
ALTER TABLE transfers ALTER COLUMN fee DROP DEFAULT;
ALTER TABLE transfers ALTER COLUMN exchange_rate DROP DEFAULT;
ALTER TABLE transfers ALTER COLUMN quote_expires_at DROP DEFAULT;
ALTER TABLE transfers ADD CONSTRAINT status_fits_the_route
    CHECK (status = 'QUOTED' OR (bank IS NULL) = (status = 'COMPLETED'));

-- receiver_amount is what the receiver paid back, in the receiver's currency.
CREATE TABLE refunds (
    id              VARCHAR(64)  PRIMARY KEY,
    transfer_id     VARCHAR(64)  NOT NULL REFERENCES transfers (id),
    idempotency_key VARCHAR(255) NOT NULL,
    amount          BIGINT       NOT NULL CHECK (amount > 0),
    receiver_amount BIGINT       NOT NULL CHECK (receiver_amount >= 0),
    CONSTRAINT one_refund_per_transfer_and_key UNIQUE (transfer_id, idempotency_key)
);

-- MOVE is the new kind. A refund is a REVERSE of a MOVE, and one MOVE can have several. So only what settles a hold is
-- unique by the transaction it resolves. The id of a bank's REVERSE already allows one per transfer.
ALTER TABLE ledger_transactions ADD COLUMN new_kind VARCHAR(16) NOT NULL DEFAULT 'HOLD';
ALTER TABLE ledger_transactions ADD COLUMN new_resolves_id VARCHAR(80) REFERENCES ledger_transactions (id);
UPDATE ledger_transactions SET new_kind = kind, new_resolves_id = resolves_id;
ALTER TABLE ledger_transactions ALTER COLUMN new_kind DROP DEFAULT;
ALTER TABLE ledger_transactions DROP CONSTRAINT only_a_hold_resolves_nothing;
ALTER TABLE ledger_transactions DROP COLUMN kind;
ALTER TABLE ledger_transactions DROP COLUMN resolves_id;
ALTER TABLE ledger_transactions RENAME COLUMN new_kind TO kind;
ALTER TABLE ledger_transactions RENAME COLUMN new_resolves_id TO resolves_id;
ALTER TABLE ledger_transactions ADD COLUMN settled_hold_id VARCHAR(80)
    GENERATED ALWAYS AS (CASE WHEN kind IN ('POST', 'CANCEL') THEN resolves_id END) ${stored};
ALTER TABLE ledger_transactions ADD CONSTRAINT a_hold_is_settled_once UNIQUE (settled_hold_id);
ALTER TABLE ledger_transactions ADD CONSTRAINT known_kind
    CHECK (kind IN ('HOLD', 'POST', 'CANCEL', 'REVERSE', 'MOVE'));
ALTER TABLE ledger_transactions ADD CONSTRAINT resolves_what_its_kind_says
    CHECK ((kind IN ('HOLD', 'MOVE')) = (resolves_id IS NULL));
