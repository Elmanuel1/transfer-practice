-- Every rate that was fetched, never edited. The newest one of a pair counts.
CREATE TABLE exchange_rates (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    from_currency CHAR(3)         NOT NULL,
    to_currency   CHAR(3)         NOT NULL,
    rate          DECIMAL(38, 18) NOT NULL CHECK (rate > 0),
    fetched_at    TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX exchange_rates_newest ON exchange_rates (from_currency, to_currency, fetched_at DESC);
