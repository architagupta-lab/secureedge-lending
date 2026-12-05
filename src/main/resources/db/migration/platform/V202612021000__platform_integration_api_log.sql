-- int_api_log: one row per external call attempt (Blueprint 8.1). Payloads are masked before insert.
create table int_api_log (
    id             bigint generated always as identity primary key,
    system         varchar(30)  not null,
    endpoint       varchar(150) not null,
    reference_id   varchar(60),
    attempt        int          not null,
    request        jsonb,
    response       jsonb,
    http_status    int,
    outcome        varchar(20)  not null,
    error_message  varchar(500),
    latency_ms     bigint       not null,
    trace_id       varchar(64),
    at             timestamptz  not null
);
create index ix_int_api_log_ref on int_api_log (reference_id);
create index ix_int_api_log_at on int_api_log (system, at desc);
