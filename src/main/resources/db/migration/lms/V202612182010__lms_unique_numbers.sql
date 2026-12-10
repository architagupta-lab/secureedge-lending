-- Task 38: remaining unique numbers on the LMS side.
-- One CBS loan account and one live mandate (UMRN) per loan; a bank transfer (UTR) is recorded once.
create unique index ux_lms_loan_account_cbs_account on lms_loan_account (cbs_account_no) where cbs_account_no is not null;
create unique index ux_lms_loan_account_umrn on lms_loan_account (umrn) where umrn is not null;
create unique index ux_lms_disbursal_utr on lms_disbursal (utr) where status = 'SUCCESS' and utr is not null;
create unique index ux_lms_refund_utr on lms_refund (utr) where status = 'SUCCESS' and utr is not null;
