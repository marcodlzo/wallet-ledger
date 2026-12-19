ALTER TABLE ledger_transactions DROP CONSTRAINT ledger_transactions_type_check;
ALTER TABLE ledger_transactions ADD CONSTRAINT ledger_transactions_type_check
    CHECK (type IN ('CASH_IN', 'TRANSFER', 'REVERSAL', 'CASH_OUT'));

-- An agent posts a cash-out, so requested_by does not say whose money it was.
ALTER TABLE ledger_transactions ADD COLUMN customer_id uuid REFERENCES users (id);
ALTER TABLE ledger_transactions ADD CONSTRAINT a_cash_out_names_the_customer
    CHECK ((type = 'CASH_OUT') = (customer_id IS NOT NULL));
CREATE INDEX ledger_cash_outs_by_customer ON ledger_transactions (customer_id, created_at) WHERE type = 'CASH_OUT';
