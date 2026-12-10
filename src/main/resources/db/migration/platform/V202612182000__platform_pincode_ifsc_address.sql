-- Task 38: pincode + IFSC masters, customer addresses, and the remaining unique-number constraints (customer side).
-- Master data itself (India Post pincode file, RBI IFSC file) is loaded separately; dev seed has a few demo rows.

-- One row per 6-digit pincode. negative_area changes only through mst_pincode_change (maker-checker); serviceable
-- (the bank lends there at all) and the rest are maintained directly by a masters admin.
create table mst_pincode (
    id               bigint generated always as identity primary key,
    pincode          varchar(6)       not null unique check (pincode ~ '^[1-9][0-9]{5}$'),
    city             varchar(100)  not null,
    district         varchar(100)  not null,
    state_code       varchar(2)    not null check (state_code ~ '^[A-Z]{2}$'),
    state_name       varchar(60)   not null,
    serviceable      boolean       not null default true,
    negative_area    boolean       not null default false,
    negative_reason  varchar(200),
    active           boolean       not null default true,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0,
    check (not negative_area or negative_reason is not null)
);
create index ix_mst_pincode_state_district on mst_pincode (state_code, district);

-- Maker-checker for the negative-area flag (it blocks new applications from that pincode).
create table mst_pincode_change (
    id               bigint generated always as identity primary key,
    pincode          varchar(6)       not null references mst_pincode (pincode),
    negative_area    boolean       not null,
    reason           varchar(200)  not null,
    status           varchar(10)   not null check (status in ('PENDING','APPROVED','REJECTED')),
    requested_by     bigint        not null,
    decided_by       bigint,
    decided_at       timestamptz,
    decision_remarks varchar(300),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create unique index ux_mst_pincode_change_pending on mst_pincode_change (pincode) where status = 'PENDING';

-- RBI IFSC directory (bank branches that take NEFT / RTGS / IMPS).
create table mst_ifsc (
    id           bigint generated always as identity primary key,
    ifsc         varchar(11)     not null unique check (ifsc ~ '^[A-Z]{4}0[A-Z0-9]{6}$'),
    bank_code    varchar(4)       not null,
    bank_name    varchar(120)  not null,
    branch_name  varchar(150)  not null,
    address      varchar(300),
    city         varchar(100)  not null,
    district     varchar(100),
    state_name   varchar(60)   not null,
    micr         varchar(9)    check (micr ~ '^[0-9]{9}$'),
    active       boolean       not null default true,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0,
    check (bank_code = substr(ifsc, 1, 4))
);
create index ix_mst_ifsc_bank_city on mst_ifsc (bank_code, city);

-- Customer addresses. Lines are encrypted (PII); pincode / city / district / state are copied from the pincode
-- master when saved, so documents and bureau files always show the master's spelling.
create table cus_address (
    id             bigint generated always as identity primary key,
    customer_id    bigint        not null references cus_customer (id),
    type           varchar(10)   not null check (type in ('CURRENT','PERMANENT','OFFICE')),
    line1          varchar(500)  not null,
    line2          varchar(500),
    landmark       varchar(300),
    pincode        varchar(6)       not null,
    city           varchar(100)  not null,
    district       varchar(100)  not null,
    state_code     varchar(2)    not null,
    state_name     varchar(60)   not null,
    communication  boolean       not null default false,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0,
    unique (customer_id, type)
);
create unique index ux_cus_address_communication on cus_address (customer_id) where communication;
create index ix_cus_address_pincode on cus_address (pincode);

-- Remaining unique numbers (customer side): one CKYC number / CBS CIF per customer, one login e-mail per staff user.
create unique index ux_cus_customer_ckyc_no on cus_customer (ckyc_no) where ckyc_no is not null;
create unique index ux_cus_customer_cbs_cif on cus_customer (cbs_cif) where cbs_cif is not null;
create unique index ux_sec_user_email on sec_user (lower(email)) where email is not null;

insert into sec_permission (id, code, description) values
 (160, 'CUSTOMER:ADDRESS_UPDATE', 'Add or change a customer''s address and communication address');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('BRANCH_OFFICER','CUSTOMER:ADDRESS_UPDATE'), ('BC_AGENT','CUSTOMER:ADDRESS_UPDATE'),
  ('CREDIT_ANALYST','CUSTOMER:ADDRESS_UPDATE'), ('OPERATIONS','CUSTOMER:ADDRESS_UPDATE')
) on conflict do nothing;
