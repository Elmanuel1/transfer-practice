-- Every rate that was fetched, never edited. The one that the provider published last counts for its pair.
CREATE TABLE exchange_rates (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    from_currency CHAR(3)         NOT NULL,
    to_currency   CHAR(3)         NOT NULL,
    rate          DECIMAL(38, 18) NOT NULL CHECK (rate > 0),
    published_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    fetched_at    TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX exchange_rates_newest ON exchange_rates (from_currency, to_currency, published_at DESC, id DESC);
