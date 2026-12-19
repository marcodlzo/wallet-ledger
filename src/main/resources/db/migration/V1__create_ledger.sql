-- All amounts are whole centavos. 10050 means PHP 100.50.

CREATE TABLE accounts (
    id         uuid PRIMARY KEY,
    owner_name varchar(100) NOT NULL,
    type       varchar(10)  NOT NULL CHECK (type IN ('USER', 'SYSTEM')),
    balance    bigint       NOT NULL DEFAULT 0,
    created_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT user_balance_not_negative CHECK (type = 'SYSTEM' OR balance >= 0)
);

CREATE TABLE ledger_transactions (
    id                  uuid PRIMARY KEY,
    type                varchar(10)  NOT NULL CHECK (type IN ('CASH_IN', 'TRANSFER')),
    amount              bigint       NOT NULL CHECK (amount > 0),
    idempotency_key     varchar(100) NOT NULL UNIQUE,
    request_fingerprint varchar(200) NOT NULL,
    created_at          timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE ledger_entries (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transaction_id uuid   NOT NULL REFERENCES ledger_transactions (id),
    account_id     uuid   NOT NULL REFERENCES accounts (id),
    amount         bigint NOT NULL CHECK (amount <> 0),
    balance_after  bigint NOT NULL
);

CREATE INDEX ledger_entries_by_account ON ledger_entries (account_id, id DESC);
CREATE INDEX ledger_entries_by_transaction ON ledger_entries (transaction_id);

-- History is never edited. A mistake is corrected by posting a new transaction.
CREATE FUNCTION reject_ledger_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME;
END;
$$;

CREATE TRIGGER ledger_entries_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_change();

CREATE TRIGGER ledger_transactions_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON ledger_transactions
    FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_change();

-- Deferred to commit, because the entries of one transaction are inserted one by one.
CREATE FUNCTION require_balanced_transaction() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    checked_id  uuid;
    entry_count bigint;
    entry_sum   numeric;
BEGIN
    IF TG_TABLE_NAME = 'ledger_transactions' THEN
        checked_id := NEW.id;
    ELSE
        checked_id := NEW.transaction_id;
    END IF;

    SELECT count(*), coalesce(sum(amount), 0)
    INTO entry_count, entry_sum
    FROM ledger_entries
    WHERE transaction_id = checked_id;

    IF entry_count < 2 OR entry_sum <> 0 THEN
        RAISE EXCEPTION 'ledger transaction % does not balance: % entries, sum %',
            checked_id, entry_count, entry_sum;
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER ledger_entries_balanced
    AFTER INSERT ON ledger_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION require_balanced_transaction();

CREATE CONSTRAINT TRIGGER ledger_transactions_balanced
    AFTER INSERT ON ledger_transactions
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION require_balanced_transaction();

-- The other side of every cash-in. Its balance goes negative: it shows how much money
-- has entered the system, and it is owed to users.
INSERT INTO accounts (id, owner_name, type)
VALUES ('00000000-0000-0000-0000-000000000001', 'Cash-in clearing', 'SYSTEM');
