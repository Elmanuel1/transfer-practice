-- The fields that the customer did not send and we may have filled in, such as 'RECEIVED_CURRENCY,PAYMENT_DATE'. Without
-- them, the row looks as if the customer had asked for our values. Older quotes do not know them, and have an empty text.
ALTER TABLE quotes ADD COLUMN omitted_fields VARCHAR(64) DEFAULT '' NOT NULL;
