-- One row for each login. A token works only while its session exists.
CREATE TABLE sessions (
    id         uuid PRIMARY KEY,
    user_id    uuid         NOT NULL REFERENCES users (id),
    device     varchar(200) NOT NULL,
    created_at timestamptz  NOT NULL,
    expires_at timestamptz  NOT NULL
);

CREATE INDEX sessions_by_user ON sessions (user_id);
