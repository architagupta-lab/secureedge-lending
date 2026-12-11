-- Task 42: second factor (SMS OTP) for staff login. One row per password-verified login waiting for its OTP.
-- Only hashes are kept: the challenge token the client holds, and the OTP (salted with the token hash).
create table sec_login_challenge (
    id          bigint generated always as identity primary key,
    token_hash  varchar(64)  not null unique,
    user_id     bigint       not null,
    otp_hash    varchar(64)  not null,
    status      varchar(10)  not null check (status in ('PENDING','USED','LOCKED')),
    attempts    int          not null default 0,
    resends     int          not null default 0,
    expires_at  timestamptz  not null,
    created_at  timestamptz  not null,
    ip          varchar(64)
);
create index ix_sec_login_challenge_user on sec_login_challenge (user_id, created_at desc);
