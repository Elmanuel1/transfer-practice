-- How far the exchange rate may fall until the payment date. Without it, the price of the quote stays fixed.
ALTER TABLE transfers ADD COLUMN max_rate_change_percent DECIMAL(4, 2)
    CHECK (max_rate_change_percent >= 0);

ALTER TABLE transfers DROP CONSTRAINT status_fits_the_route;
ALTER TABLE transfers ADD CONSTRAINT status_fits_the_route
    CHECK (status IN ('QUOTED', 'SCHEDULED', 'CANCELLED') OR (bank IS NULL) = (status = 'COMPLETED'));
