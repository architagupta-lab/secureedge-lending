-- Task 42: a server-side record per login, so the concurrent-login limit and the 15-minute idle timeout can be enforced.
create table sec_session (
    id               bigint generated always as identity primary key,
    user_id          bigint       not null,
    created_at       timestamptz  not null,
    last_activity_at timestamptz  not null,
    revoked_at       timestamptz,
    revoke_reason    varchar(20),            -- LOGOUT, EVICTED (limit reached), IDLE, PASSWORD, REUSE
    ip               varchar(64),
    device           varchar(255)
);
create index ix_sec_session_user on sec_session (user_id) where revoked_at is null;
alter table sec_refresh_token add column session_id bigint;
