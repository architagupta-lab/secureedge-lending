-- Task 42: refresh tokens are looked up by session when a session ends (logout, eviction, idle timeout).
create index ix_sec_refresh_token_session on sec_refresh_token (session_id);
