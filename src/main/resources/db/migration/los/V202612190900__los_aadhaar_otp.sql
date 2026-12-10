-- Task 39: Aadhaar OTP eKYC. The Aadhaar number is never stored: only the vendor's OTP transaction id (while the OTP is
-- pending) and, on success, the vendor's reference token on the verification row (los_kyc_verification.vendor_ref).
alter table los_kyc_verification drop constraint los_kyc_verification_check_type_check;
alter table los_kyc_verification add constraint los_kyc_verification_check_type_check
    check (check_type in ('PAN','UPI_NAME','PENNY_DROP','IFSC','AADHAAR_OTP'));

create table los_aadhaar_otp (
    id              bigint generated always as identity primary key,
    application_id  bigint       not null references los_application (id),
    applicant_id    bigint       not null references los_applicant (id),
    otp_txn_ref     varchar(80)  not null,                 -- vendor OTP transaction id (not the Aadhaar number)
    status          varchar(12)  not null check (status in ('PENDING','VERIFIED','FAILED','EXPIRED','SUPERSEDED')),
    attempts        int          not null default 0,
    consent_at      timestamptz  not null,                 -- customer consent for Aadhaar authentication
    expires_at      timestamptz  not null,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_aadhaar_otp_applicant on los_aadhaar_otp (applicant_id, id desc);
