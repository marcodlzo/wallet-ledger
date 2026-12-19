CREATE INDEX ledger_cash_ins_by_agent ON ledger_transactions (requested_by, created_at DESC) WHERE type = 'CASH_IN';
