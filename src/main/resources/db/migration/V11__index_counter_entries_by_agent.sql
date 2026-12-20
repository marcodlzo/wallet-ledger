-- The counter lists cash-outs too, and adds up everything that went in and out of the cash drawer.
CREATE INDEX ledger_counter_entries_by_agent ON ledger_transactions (requested_by, created_at DESC)
    WHERE type IN ('CASH_IN', 'CASH_OUT', 'REVERSAL');
DROP INDEX ledger_cash_ins_by_agent;
