-- What a bank needs to deliver a payment. Transfers from before this change have no account number, bank or message.
ALTER TABLE transfers ADD COLUMN counterparty_account_number VARCHAR(34);
ALTER TABLE transfers ADD COLUMN counterparty_bank VARCHAR(11);
ALTER TABLE transfers ADD COLUMN message VARCHAR(140);
ALTER TABLE transfers ADD COLUMN payment_date DATE;
UPDATE transfers SET payment_date = CAST(quote_expires_at AS DATE);
ALTER TABLE transfers ALTER COLUMN payment_date SET NOT NULL;

-- Why a bank rejected or returned it: a code from the ISO 20022 lists.
ALTER TABLE transfers ADD COLUMN reason_code VARCHAR(4);
ALTER TABLE transfers ADD CONSTRAINT only_a_failure_has_a_reason
    CHECK (reason_code IS NULL OR status = 'REJECTED' OR return_received);

ALTER TABLE transfers DROP CONSTRAINT status_fits_the_route;
ALTER TABLE transfers ADD CONSTRAINT status_fits_the_route
    CHECK (status IN ('QUOTED', 'SCHEDULED') OR (bank IS NULL) = (status = 'COMPLETED'));
CREATE INDEX transfers_by_status_and_payment_date ON transfers (status, payment_date);

-- Who owns a customer account. The country is an ISO 3166 code. No migration adds a customer, so this expects none: with
-- one, it stops here, because nobody knows the address.
ALTER TABLE accounts ADD COLUMN holder_name VARCHAR(140);
ALTER TABLE accounts ADD COLUMN holder_street VARCHAR(140);
ALTER TABLE accounts ADD COLUMN holder_postcode VARCHAR(16);
ALTER TABLE accounts ADD COLUMN holder_town VARCHAR(140);
ALTER TABLE accounts ADD COLUMN holder_country CHAR(2);
ALTER TABLE accounts ADD CONSTRAINT only_customers_have_a_holder CHECK (
    CASE WHEN kind = 'CUSTOMER'
         THEN holder_name IS NOT NULL AND holder_street IS NOT NULL AND holder_postcode IS NOT NULL
              AND holder_town IS NOT NULL AND holder_country IS NOT NULL
         ELSE holder_name IS NULL END);
