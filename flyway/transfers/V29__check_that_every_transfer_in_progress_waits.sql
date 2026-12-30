SET LOCAL lock_timeout = '3s';
ALTER TABLE transfers VALIDATE CONSTRAINT in_progress_waits;
