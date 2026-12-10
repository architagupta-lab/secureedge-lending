-- Task 40: CKYC (Central KYC Registry, CERSAI) search and download. On a mock until the bank has CERSAI access.
alter table los_kyc_verification drop constraint los_kyc_verification_check_type_check;
alter table los_kyc_verification add constraint los_kyc_verification_check_type_check
    check (check_type in ('PAN','UPI_NAME','PENNY_DROP','IFSC','AADHAAR_OTP','CKYC'));

-- One CKYC hit per successful search: download (OTP consent of the customer) and what was downloaded.
-- record_json = the downloaded KYC record, encrypted (name, father / spouse, DOB, gender, addresses, ID documents).
create table los_ckyc_record (
    id                 bigint generated always as identity primary key,
    application_id     bigint       not null references los_application (id),
    applicant_id       bigint       not null references los_applicant (id),
    customer_id        bigint       not null references cus_customer (id),
    verification_id    bigint       not null references los_kyc_verification (id),
    search_ref         varchar(80)  not null,                 -- registry's reference of the search hit
    masked_ckyc_no     varchar(20)  not null,
    status             varchar(12)  not null check (status in ('FOUND','OTP_SENT','DOWNLOADED','FAILED','SUPERSEDED')),
    otp_txn_ref        varchar(80),
    otp_attempts       int          not null default 0,
    otp_expires_at     timestamptz,
    consent_at         timestamptz,
    downloaded_at      timestamptz,
    kyc_date           date,
    record_json        text,
    address_applied_as varchar(10)  check (address_applied_as in ('CURRENT','PERMANENT')),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_ckyc_record_applicant on los_ckyc_record (applicant_id, id desc);
create index ix_los_ckyc_record_application on los_ckyc_record (application_id);
create index ix_los_ckyc_record_verification on los_ckyc_record (verification_id);
create index ix_los_ckyc_record_customer on los_ckyc_record (customer_id);

-- Not task 40: index missing from V202612190900 (task 39) - LookupIndexIntegrationTest requires it.
create index if not exists ix_los_aadhaar_otp_application on los_aadhaar_otp (application_id);
