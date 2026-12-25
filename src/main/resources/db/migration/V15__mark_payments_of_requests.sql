-- Someone who pays a request never sees the mobile number of the other person, so the list of recent recipients
-- must leave these transfers out. Null in rows from before, which can't be changed: there, only the end of the
-- fingerprint tells.
ALTER TABLE ledger_transactions ADD COLUMN pays_request boolean;
