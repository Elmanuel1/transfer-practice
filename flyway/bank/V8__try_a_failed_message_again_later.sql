-- A message that cannot be processed waits until then, so that the later messages of the bank go on. Empty until it fails.
SET LOCAL lock_timeout = '3s';

ALTER TABLE bank_messages
    ADD COLUMN try_again_at TIMESTAMP WITH TIME ZONE;
