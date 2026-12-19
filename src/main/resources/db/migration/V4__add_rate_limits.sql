-- Counts how often something was tried, for example logins for one mobile number.
-- It is in the database, so the limit also holds when several servers run.
CREATE TABLE rate_limits (
    key            varchar(100) PRIMARY KEY,
    attempts       integer      NOT NULL,
    window_ends_at timestamptz  NOT NULL
);
