-- A browser or phone on which the user logged in before. It can still log in while strangers
-- use up the attempts for the mobile number.
CREATE TABLE known_devices (
    id           uuid PRIMARY KEY,
    user_id      uuid        NOT NULL REFERENCES users (id),
    token_hash   varchar(64) NOT NULL UNIQUE,
    last_used_at timestamptz NOT NULL
);
CREATE INDEX known_devices_by_user ON known_devices (user_id);

-- Leads from a login to its device, so that logging out a lost phone also forgets the phone.
ALTER TABLE sessions ADD COLUMN known_device_id uuid REFERENCES known_devices (id) ON DELETE SET NULL;
CREATE INDEX sessions_by_known_device ON sessions (known_device_id);

-- Shows users who got into their account, and who tried to.
CREATE TABLE login_attempts (
    id           uuid PRIMARY KEY,
    user_id      uuid         NOT NULL REFERENCES users (id),
    successful   boolean      NOT NULL,
    device       varchar(200) NOT NULL,
    known_device boolean      NOT NULL,
    attempted_at timestamptz  NOT NULL
);
CREATE INDEX login_attempts_by_user ON login_attempts (user_id, successful, attempted_at DESC);
