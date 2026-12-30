-- The payments that one bank gets from us. Every proxy has a database of its own with these tables. The id is the id of the
-- transfer, so the bank gets a payment once, whatever is repeated.
CREATE TABLE payments (
    id                      VARCHAR(64) PRIMARY KEY,
    amount                  DECIMAL(19, 3) NOT NULL CHECK (amount > 0),
    currency                CHAR(3)        NOT NULL,
    sender_account_id       VARCHAR(64),
    sender_name             VARCHAR(140),
    sender_street           VARCHAR(140),
    sender_postcode         VARCHAR(16),
    sender_town             VARCHAR(140),
    sender_country          CHAR(2),
    receiver_name           VARCHAR(140),
    receiver_bank           VARCHAR(11),
    receiver_account_number VARCHAR(34),
    message                 VARCHAR(140),
    status                  VARCHAR(16)    NOT NULL,
    -- Why the bank did not pay it: a code from the ISO 20022 lists.
    reason_code             VARCHAR(4),
    cancelled_by            VARCHAR(16),
    -- Both are saved before the bank is called. So after a crash it is known that the bank may have the payment.
    sends                   SMALLINT       NOT NULL DEFAULT 0 CHECK (sends BETWEEN 0 AND 3),
    first_sent_at           TIMESTAMP WITH TIME ZONE,
    last_sent_at            TIMESTAMP WITH TIME ZONE,
    -- What the proxy asks the bank next, and when.
    next_call               VARCHAR(32),
    next_call_at            TIMESTAMP WITH TIME ZONE,
    -- Until then, one instance of the proxy works on the payment, and the others leave it alone.
    claimed_until           TIMESTAMP WITH TIME ZONE,
    created_at              TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT known_status CHECK (status IN ('PENDING', 'IN_PROGRESS', 'PAID', 'NOT_PAID', 'CANCELLED')),
    CONSTRAINT known_next_call CHECK (next_call IN ('SEND', 'FIND_STATUS', 'REQUEST_CANCELLATION')),
    CONSTRAINT known_canceller CHECK (cancelled_by IN ('CUSTOMER', 'TIME_LIMIT', 'BANK_UNAVAILABLE', 'NOT_FOUND')),
    -- A payment that is cancelled before it reached the proxy has neither, and can never be sent.
    CONSTRAINT all_people_or_none CHECK (
        num_nulls(sender_account_id, sender_name, sender_street, sender_postcode, sender_town, sender_country,
                  receiver_name, receiver_bank, receiver_account_number) IN (0, 9)),
    CONSTRAINT only_a_whole_payment_is_sent_next CHECK (next_call <> 'SEND' OR receiver_name IS NOT NULL),
    CONSTRAINT sends_have_a_time CHECK (
        CASE WHEN sends = 0 THEN num_nulls(first_sent_at, last_sent_at) = 2
             ELSE num_nulls(first_sent_at, last_sent_at) = 0 AND first_sent_at <= last_sent_at END),
    CONSTRAINT sends_fit_the_status CHECK (
        CASE status WHEN 'PENDING' THEN sends = 0
                    WHEN 'CANCELLED' THEN TRUE
                    ELSE sends > 0 END),
    -- So a payment that is not final is never forgotten.
    CONSTRAINT next_call_fits_the_status CHECK (
        num_nulls(next_call, next_call_at) = CASE WHEN status IN ('PENDING', 'IN_PROGRESS') THEN 0 ELSE 2 END),
    CONSTRAINT only_a_failure_has_a_reason CHECK (reason_code IS NULL OR status = 'NOT_PAID'),
    CONSTRAINT only_a_cancelled_payment_has_a_canceller CHECK ((cancelled_by IS NOT NULL) = (status = 'CANCELLED'))
);

-- Every instance asks again and again for the payments that are due.
CREATE INDEX payments_by_next_call ON payments (next_call_at) WHERE next_call_at IS NOT NULL;

-- One for each payment. The message id is the one that the bank got last, and is empty until a message goes out.
CREATE TABLE cancellation_requests (
    payment_id   VARCHAR(64) PRIMARY KEY REFERENCES payments (id),
    requested_by VARCHAR(16) NOT NULL,
    status       VARCHAR(16) NOT NULL,
    -- Why the payment should be cancelled, and what the bank answered last with its reason: codes from the ISO 20022 lists.
    reason_code  VARCHAR(4)  NOT NULL,
    answer       VARCHAR(4),
    answer_reason_code VARCHAR(4),
    messages     SMALLINT    NOT NULL DEFAULT 0 CHECK (messages BETWEEN 0 AND 2),
    message_id   VARCHAR(64) UNIQUE,
    requested_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at      TIMESTAMP WITH TIME ZONE,
    decided_at   TIMESTAMP WITH TIME ZONE,
    CONSTRAINT known_requester CHECK (requested_by IN ('CUSTOMER', 'TIME_LIMIT', 'BANK_UNAVAILABLE', 'NOT_FOUND')),
    CONSTRAINT known_cancellation_status CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED')),
    CONSTRAINT known_answer CHECK (answer IN ('CNCL', 'RJCR', 'PDCR')),
    CONSTRAINT messages_have_an_id CHECK (num_nulls(message_id, sent_at) = CASE WHEN messages = 0 THEN 2 ELSE 0 END),
    CONSTRAINT only_a_message_has_an_answer CHECK (answer IS NULL OR messages > 0),
    CONSTRAINT only_an_answer_has_a_reason CHECK (answer_reason_code IS NULL OR answer IS NOT NULL),
    CONSTRAINT only_a_decision_has_a_time CHECK ((decided_at IS NULL) = (status = 'PENDING'))
);

-- Money that a bank sent back after it paid. A payment has at most one. It waits until the transfer side has saved it.
CREATE TABLE returns (
    payment_id   VARCHAR(64) PRIMARY KEY REFERENCES payments (id),
    amount       DECIMAL(19, 3) NOT NULL CHECK (amount > 0),
    reason_code  VARCHAR(4),
    received_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    confirmed_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX returns_to_confirm ON returns (received_at) WHERE confirmed_at IS NULL;

-- What a bank reported to the webhook, and each answer that disagrees with a final result. It has no name and no account number.
-- An answer to a call has no message id. The payment is not a foreign key, because a bank can name one that we do not have.
CREATE TABLE bank_messages (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    message_id  VARCHAR(255) UNIQUE,
    payment_id  VARCHAR(64) NOT NULL,
    code        VARCHAR(64) NOT NULL,
    received_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX bank_messages_by_payment ON bank_messages (payment_id);
