SET LOCAL lock_timeout = '3s';
ALTER TABLE transfers VALIDATE CONSTRAINT cancellation_fits_the_status;
