-- A statement reads one month. For an account with a long history, that meant reading every transaction there is.
-- CONCURRENTLY lets payments continue while the index is built. It can't run in a transaction, see the .conf file.

-- The build waits for payments that started before it. Giving up would leave a failed migration to repair by hand.
SELECT set_config('wallet.lock_timeout', current_setting('lock_timeout'), false);
SET lock_timeout = 0;

-- A build that was stopped halfway leaves an index that is never used, and slows down payments.
DROP INDEX CONCURRENTLY IF EXISTS ledger_transactions_by_time;
CREATE INDEX CONCURRENTLY ledger_transactions_by_time ON ledger_transactions (created_at);

-- The application uses this connection again.
SELECT set_config('lock_timeout', current_setting('wallet.lock_timeout'), false);
