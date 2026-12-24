-- The optional fields that the customer left out, by name, with a comma between them. The other columns have the values
-- that we filled in, so without this a repeat with another body looks like the same one. For older quotes it is not known,
-- and they count as having left out nothing.
ALTER TABLE quotes ADD COLUMN left_out VARCHAR(64) DEFAULT '' NOT NULL;
