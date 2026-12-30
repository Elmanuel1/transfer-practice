-- The code has the list of values. With a second list here, a new value would need a migration before the app could save it.
-- The rules on which values fit together stay.
SET LOCAL lock_timeout = '3s';

ALTER TABLE payments
    DROP CONSTRAINT known_status,
    DROP CONSTRAINT known_next_call,
    DROP CONSTRAINT known_canceller;

ALTER TABLE cancellation_requests
    DROP CONSTRAINT known_requester,
    DROP CONSTRAINT known_cancellation_status,
    DROP CONSTRAINT known_answer;
