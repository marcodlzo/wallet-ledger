-- Assumes there are no user accounts yet: version 1 was never deployed.

CREATE TABLE users (
    id            uuid PRIMARY KEY,
    mobile_number varchar(13)  NOT NULL UNIQUE,
    full_name     varchar(100) NOT NULL,
    password_hash varchar(200) NOT NULL,
    role          varchar(10)  NOT NULL CHECK (role IN ('USER', 'AGENT')),
    created_at    timestamptz  NOT NULL DEFAULT now()
);

ALTER TABLE accounts DROP COLUMN owner_name;
ALTER TABLE accounts ADD COLUMN owner_id uuid REFERENCES users (id);
ALTER TABLE accounts ADD CONSTRAINT user_account_has_owner CHECK (type = 'SYSTEM' OR owner_id IS NOT NULL);
CREATE INDEX accounts_by_owner ON accounts (owner_id);

-- Keys are chosen by clients, so one user's keys must not collide with another's.
ALTER TABLE ledger_transactions ADD COLUMN requested_by uuid NOT NULL REFERENCES users (id);
ALTER TABLE ledger_transactions DROP CONSTRAINT ledger_transactions_idempotency_key_key;
ALTER TABLE ledger_transactions ADD CONSTRAINT one_transaction_per_user_and_key
    UNIQUE (requested_by, idempotency_key);
