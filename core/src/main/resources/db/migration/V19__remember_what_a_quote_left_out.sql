-- Which of the received currency, the payment date and the rate limit the customer left out, by name, with a comma between
-- them. Their columns have what we filled in, so without this a repeat with another body looks like the same one. For older
-- quotes it is not known, and they count as having left out nothing.
ALTER TABLE quotes ADD COLUMN left_out VARCHAR(64) DEFAULT '' NOT NULL;
