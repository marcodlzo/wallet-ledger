-- The customer shows a code at the counter to agree to a cash-out.
CREATE TABLE cash_out_codes (
    id         uuid PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id),
    account_id uuid        NOT NULL REFERENCES accounts (id),
    code_hash  varchar(64) NOT NULL,
    amount     bigint      NOT NULL CHECK (amount > 0),
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    used_at    timestamptz
);
CREATE INDEX cash_out_codes_by_user ON cash_out_codes (user_id, created_at DESC);
