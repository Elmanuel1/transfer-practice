-- The payment date comes for every payment for a later day whose money we have.
UPDATE quotes SET payment_date = (now() AT TIME ZONE 'UTC')::DATE
FROM transfers
WHERE transfers.quote_id = quotes.id AND status = 'SCHEDULED' AND waiting_for IS NULL AND payment_date > (now() AT TIME ZONE 'UTC')::DATE;
