-- Written by the sender, shown to both people.
ALTER TABLE ledger_transactions ADD COLUMN note varchar(100);

-- The fingerprint now contains the note too.
ALTER TABLE ledger_transactions ALTER COLUMN request_fingerprint TYPE varchar(300);
