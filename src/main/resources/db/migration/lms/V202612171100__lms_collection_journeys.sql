-- Blueprint 16.4: 31-60 is human tele-calling plus bot, 61-90 field visit. Written reminders now come from the journey
-- (frequency-capped, paused on dispute), so the collection-module reminder SMS is retired.
update cfg_collection_strategy set channel = 'TELE' where bucket = '31-60';
update cfg_collection_strategy set reminder_template = null;
update lms_collection_case set reminder_pending = false;

-- journey risk signals and bot promises look cases up by loan (any status)
create index if not exists ix_lms_collection_case_loan on lms_collection_case (loan_account_id);
