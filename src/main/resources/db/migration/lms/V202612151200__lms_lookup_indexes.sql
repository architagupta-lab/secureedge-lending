-- Indexes for lookup columns. lms_loan_account.customer_id was the critical one: borrower-level IRACP classification
-- (EOD #7) looked up each borrower's loans with a full scan - quadratic, ~10^10 row reads at 1 lakh loans.
create index if not exists ix_lms_loan_account_customer on lms_loan_account (customer_id);
create index if not exists ix_lms_loan_account_sanction on lms_loan_account (sanction_id);
create index if not exists ix_lms_receipt_loan on lms_receipt (loan_account_id);
create index if not exists ix_lms_receipt_allocation_receipt on lms_receipt_allocation (receipt_id);
create index if not exists ix_lms_receipt_allocation_charge on lms_receipt_allocation (charge_id);
create index if not exists ix_lms_nach_presentation_receipt on lms_nach_presentation (receipt_id);
create index if not exists ix_lms_foreclosure_quote_loan on lms_foreclosure_quote (loan_account_id);
create index if not exists ix_lms_foreclosure_quote_receipt on lms_foreclosure_quote (receipt_id);
create index if not exists ix_lms_modification_loan on lms_modification (loan_account_id);
create index if not exists ix_lms_npa_action_loan on lms_npa_action (loan_account_id);
create index if not exists ix_lms_refund_loan on lms_refund (loan_account_id);
create index if not exists ix_lms_restructure_request_loan on lms_restructure_request (loan_account_id);
create index if not exists ix_rpt_loan_snapshot_loan on rpt_loan_snapshot (loan_account_id);
