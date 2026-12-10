-- Rejection letter (system generated, Fair Practices Code: main reason for rejection in writing) stored on the application.
insert into mst_lookup (type, code, description, sort_order) values
 ('DOCUMENT_TYPE', 'REJECTION_LETTER', 'Rejection letter (system generated)', 58)
on conflict do nothing;
