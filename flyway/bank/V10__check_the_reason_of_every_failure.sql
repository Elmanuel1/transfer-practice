SET LOCAL lock_timeout = '3s';

ALTER TABLE payments VALIDATE CONSTRAINT only_a_failure_has_a_reason;
