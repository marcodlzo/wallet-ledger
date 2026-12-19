-- A wrong cash-in is never deleted. A second transaction takes the money back and points to the first.
ALTER TABLE ledger_transactions DROP CONSTRAINT ledger_transactions_type_check;
ALTER TABLE ledger_transactions ADD CONSTRAINT ledger_transactions_type_check
    CHECK (type IN ('CASH_IN', 'TRANSFER', 'REVERSAL'));

-- Unique, so the same transaction cannot be reversed twice, even by two requests at once.
ALTER TABLE ledger_transactions ADD COLUMN reverses uuid UNIQUE REFERENCES ledger_transactions (id);
ALTER TABLE ledger_transactions ADD CONSTRAINT only_a_reversal_points_back
    CHECK ((type = 'REVERSAL') = (reverses IS NOT NULL));
