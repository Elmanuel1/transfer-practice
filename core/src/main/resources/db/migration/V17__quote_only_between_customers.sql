-- Our own accounts, such as fee income, cannot send or receive a payment.
ALTER TABLE quotes ADD COLUMN customer_kind VARCHAR(16) GENERATED ALWAYS AS ('CUSTOMER') ${stored};
ALTER TABLE quotes ADD CONSTRAINT sender_is_a_customer
    FOREIGN KEY (account_id, customer_kind) REFERENCES accounts (id, kind);
ALTER TABLE quotes ADD CONSTRAINT receiver_is_a_customer
    FOREIGN KEY (receiver_account_id, customer_kind) REFERENCES accounts (id, kind);
