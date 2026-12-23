-- One person can have several accounts, so their name and address are stored once. The country is an ISO 3166 code.
CREATE TABLE users (
    id       VARCHAR(64)  PRIMARY KEY,
    name     VARCHAR(140) NOT NULL,
    street   VARCHAR(140) NOT NULL,
    postcode VARCHAR(16)  NOT NULL,
    town     VARCHAR(140) NOT NULL,
    country  CHAR(2)      NOT NULL
);

-- One user per account, with the same id. Two people can have one name, so nobody is merged.
INSERT INTO users (id, name, street, postcode, town, country)
SELECT id, holder_name, holder_street, holder_postcode, holder_town, holder_country FROM accounts WHERE kind = 'CUSTOMER';

ALTER TABLE accounts ADD COLUMN user_id VARCHAR(64) REFERENCES users (id);
UPDATE accounts SET user_id = id WHERE kind = 'CUSTOMER';
ALTER TABLE accounts ADD CONSTRAINT only_customers_have_a_user CHECK ((kind = 'CUSTOMER') = (user_id IS NOT NULL));

ALTER TABLE accounts DROP CONSTRAINT only_customers_have_a_holder;
ALTER TABLE accounts DROP COLUMN holder_name;
ALTER TABLE accounts DROP COLUMN holder_street;
ALTER TABLE accounts DROP COLUMN holder_postcode;
ALTER TABLE accounts DROP COLUMN holder_town;
ALTER TABLE accounts DROP COLUMN holder_country;
