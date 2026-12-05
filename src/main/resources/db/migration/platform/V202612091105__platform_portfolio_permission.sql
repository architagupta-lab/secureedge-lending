insert into sec_permission (id, code, description) values (96, 'LMS_PORTFOLIO:VIEW', 'Portfolio asset quality and provisioning');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r, sec_permission p
where r.code in ('ACCOUNTS','AUDITOR','ADMIN','OPERATIONS','COLLECTION_MANAGER','SANCTIONING_AUTHORITY') and p.code = 'LMS_PORTFOLIO:VIEW'
on conflict do nothing;
