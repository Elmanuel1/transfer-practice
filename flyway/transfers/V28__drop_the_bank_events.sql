-- Each bank reports to its own proxy, which has a table for its messages. No app reads or writes this one.
-- A transfer in progress always waits: for its bank, or for the ledger. V29 checks the rows that are there, with a lock that lets payments go on.
SET LOCAL lock_timeout = '3s';
DROP TABLE bank_events;
ALTER TABLE transfers ADD CONSTRAINT in_progress_waits CHECK (status <> 'IN_PROGRESS' OR waiting_for IS NOT NULL) NOT VALID;
