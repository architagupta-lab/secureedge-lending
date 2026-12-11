-- Task 47: the monitoring gauge counts FAILED outbox messages every 30 seconds; keep that cheap on a large table.
create index ix_int_outbox_failed on int_outbox (id) where status = 'FAILED';
