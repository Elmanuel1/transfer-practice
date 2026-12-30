-- When the money came back. The change of the row is what tells the transfer side, as with a result.
ALTER TABLE payments ADD COLUMN returned_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE payments ADD CONSTRAINT only_a_paid_payment_comes_back CHECK (returned_at IS NULL OR status = 'PAID') NOT VALID;
