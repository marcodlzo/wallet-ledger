-- The daily limit adds up what one user has sent today, for every transfer.
CREATE INDEX ledger_transfers_by_sender ON ledger_transactions (requested_by, created_at) WHERE type = 'TRANSFER';
