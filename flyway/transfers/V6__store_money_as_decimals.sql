-- 1050 cents become 10.50. Three decimals is the most that a currency has; the code knows how many each one uses.
ALTER TABLE accounts ALTER COLUMN starting_balance SET DATA TYPE DECIMAL(19, 3);
ALTER TABLE accounts ALTER COLUMN posted_balance SET DATA TYPE DECIMAL(19, 3);
ALTER TABLE accounts ALTER COLUMN held_amount SET DATA TYPE DECIMAL(19, 3);
UPDATE accounts
SET starting_balance = starting_balance / 100, posted_balance = posted_balance / 100, held_amount = held_amount / 100;

ALTER TABLE transfers ALTER COLUMN amount SET DATA TYPE DECIMAL(19, 3);
ALTER TABLE transfers ALTER COLUMN fee SET DATA TYPE DECIMAL(19, 3);
ALTER TABLE transfers ALTER COLUMN received_amount SET DATA TYPE DECIMAL(19, 3);
UPDATE transfers SET amount = amount / 100, fee = fee / 100, received_amount = received_amount / 100;

ALTER TABLE refunds ALTER COLUMN amount SET DATA TYPE DECIMAL(19, 3);
ALTER TABLE refunds ALTER COLUMN receiver_amount SET DATA TYPE DECIMAL(19, 3);
UPDATE refunds SET amount = amount / 100, receiver_amount = receiver_amount / 100;

ALTER TABLE ledger_entries ALTER COLUMN amount SET DATA TYPE DECIMAL(19, 3);
UPDATE ledger_entries SET amount = amount / 100;
