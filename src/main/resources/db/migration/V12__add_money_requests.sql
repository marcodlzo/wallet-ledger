-- One person asks another for money. A request moves nothing: paying it is an ordinary transfer.
CREATE TABLE money_requests (
    id              uuid PRIMARY KEY,
    requester_id    uuid         NOT NULL REFERENCES users (id),
    account_id      uuid         NOT NULL REFERENCES accounts (id),
    payer_id        uuid         NOT NULL REFERENCES users (id),
    amount          bigint       NOT NULL CHECK (amount > 0),
    note            varchar(100),
    idempotency_key varchar(100) NOT NULL,
    status          varchar(10)  NOT NULL CHECK (status IN ('OPEN', 'PAID', 'DECLINED', 'CANCELLED')),
    created_at      timestamptz  NOT NULL,
    expires_at      timestamptz  NOT NULL,
    closed_at       timestamptz,
    CONSTRAINT nobody_asks_themselves CHECK (requester_id <> payer_id),
    CONSTRAINT only_a_closed_request_has_an_end CHECK ((status = 'OPEN') = (closed_at IS NULL)),
    -- A retry after a lost reply must not ask twice, because then the other person might pay twice.
    UNIQUE (requester_id, idempotency_key)
);
CREATE INDEX money_requests_by_requester ON money_requests (requester_id, created_at DESC);
CREATE INDEX open_money_requests_by_payer ON money_requests (payer_id, created_at DESC) WHERE status = 'OPEN';
