-- Charge master (task 32; Blueprint 8.1 cfg_product_charge, bank schedule of charges). Every charge code a product may use
-- is defined once here: its name, the point in the loan's life where it is levied, GST default, and - for document
-- copies - the number of free copies per financial year. cfg_product_charge (the amount per product) must use a code from
-- this list, so a misspelt code can no longer be configured and silently never levied.
create table cfg_charge_type (
    code            varchar(30)  primary key,
    name            varchar(100) not null,
    description     varchar(300),
    levy_point      varchar(20)  not null check (levy_point in ('SANCTION', 'DISBURSAL', 'EOD_OVERDUE', 'NACH_BOUNCE',
                        'FORECLOSURE', 'PREPAYMENT', 'DUE_DATE_CHANGE', 'DOCUMENT_ISSUE', 'MANUAL')),
    document_type   varchar(25)  check (document_type in ('NOC', 'SOA', 'INTEREST_CERTIFICATE', 'REPAYMENT_SCHEDULE')),
    free_per_year   int          check (free_per_year between 0 and 99),
    manual_allowed  boolean      not null default false,
    gst_default     boolean      not null default true,
    active          boolean      not null default true,
    created_at      timestamptz  not null default now(),
    updated_at      timestamptz,
    check ((levy_point = 'DOCUMENT_ISSUE') = (document_type is not null))
);
create unique index ux_cfg_charge_type_document on cfg_charge_type (document_type) where document_type is not null and active;

insert into cfg_charge_type (code, name, description, levy_point, document_type, free_per_year, manual_allowed, gst_default) values
 ('PROCESSING_FEE',         'Processing fee',                     'Deducted from the disbursal (computed at sanction)', 'SANCTION', null, null, false, true),
 ('PENAL_CHARGE',           'Late payment (penal) charge',        'Once per instalment, on its first overdue day (EOD)', 'EOD_OVERDUE', null, null, false, false),
 ('BOUNCE_CHARGE',          'NACH / AutoPay bounce charge',       'When a presentation is returned unpaid', 'NACH_BOUNCE', null, null, false, false),
 ('FORECLOSURE_CHARGE',     'Foreclosure charge',                 'On foreclosure; none on floating-rate loans to individuals (RBI)', 'FORECLOSURE', null, null, false, true),
 ('PREPAYMENT_CHARGE',      'Part-prepayment charge',             'On a part-prepayment; none on floating-rate loans to individuals (RBI)', 'PREPAYMENT', null, null, false, true),
 ('STAMP_DUTY',             'Stamp duty',                         'Pass-through to the state; levied at disbursal', 'DISBURSAL', null, null, false, false),
 ('CERSAI_CHARGE',          'CERSAI registration fee',            'Security interest registration; levied at disbursal', 'DISBURSAL', null, null, false, true),
 ('DUE_DATE_CHANGE_CHARGE', 'EMI due-date change fee',            'When a due-date change is approved', 'DUE_DATE_CHANGE', null, null, false, true),
 ('NOC_DUPLICATE_CHARGE',   'Duplicate NOC',                      'NOC copies beyond the free ones', 'DOCUMENT_ISSUE', 'NOC', 1, false, true),
 ('SOA_CHARGE',             'Statement of account copy',          'Statements beyond the free ones in a financial year', 'DOCUMENT_ISSUE', 'SOA', 2, false, true),
 ('INTEREST_CERT_CHARGE',   'Duplicate interest certificate',     'Certificates beyond the free ones in a financial year', 'DOCUMENT_ISSUE', 'INTEREST_CERTIFICATE', 1, false, true),
 ('SCHEDULE_COPY_CHARGE',   'Repayment schedule copy',            'Schedules beyond the free ones in a financial year', 'DOCUMENT_ISSUE', 'REPAYMENT_SCHEDULE', 1, false, true),
 ('DOCUMENT_COPY_CHARGE',   'Copy of loan documents',             'Photocopies / retrieval of loan documents on request', 'MANUAL', null, null, true, true),
 ('MANDATE_SWAP_CHARGE',    'NACH / AutoPay mandate swap',        'Change of the auto-debit bank account', 'MANUAL', null, null, true, true),
 ('LEGAL_VERIFICATION_CHARGE', 'Legal verification fee',          'Legal opinion on the property (secured loans)', 'MANUAL', null, null, true, true),
 ('VALUATION_CHARGE',       'Valuation fee',                      'Valuation of the security (secured loans)', 'MANUAL', null, null, true, true);

-- codes already configured on products but not in the list above stay valid (as manual-only until reviewed)
insert into cfg_charge_type (code, name, description, levy_point, manual_allowed, gst_default)
select distinct pc.charge_code, initcap(replace(pc.charge_code, '_', ' ')), 'Imported from product charges - review', 'MANUAL',
       false, true
from cfg_product_charge pc where not exists (select 1 from cfg_charge_type t where t.code = pc.charge_code);

alter table cfg_product_charge add constraint fk_cfg_product_charge_type foreign key (charge_code) references cfg_charge_type (code);
