-- Someone who no longer wants to be asked for money by another person. Transfers are not affected.
CREATE TABLE blocked_people (
    id         uuid PRIMARY KEY,
    blocker_id uuid        NOT NULL REFERENCES users (id),
    blocked_id uuid        NOT NULL REFERENCES users (id),
    created_at timestamptz NOT NULL,
    CONSTRAINT nobody_blocks_themselves CHECK (blocker_id <> blocked_id),
    UNIQUE (blocker_id, blocked_id)
);

-- A request by a blocked person is kept, but never shown to the person who was asked. So that person can't have
-- answered it.
ALTER TABLE money_requests ADD COLUMN withheld boolean NOT NULL DEFAULT false;
ALTER TABLE money_requests ADD CONSTRAINT nobody_answers_a_withheld_request
    CHECK (NOT withheld OR status IN ('OPEN', 'CANCELLED'));
