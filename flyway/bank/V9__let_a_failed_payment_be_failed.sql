-- NOT_PAID gets the name FAILED. Both are allowed, because the version of the proxy before still writes NOT_PAID.
SET LOCAL lock_timeout = '3s';

ALTER TABLE payments
    DROP CONSTRAINT only_a_failure_has_a_reason,
    ADD CONSTRAINT only_a_failure_has_a_reason CHECK (reason_code IS NULL OR status IN ('NOT_PAID', 'FAILED')) NOT VALID;
