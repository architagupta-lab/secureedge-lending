-- Branch master maintenance permission (added after V202612010905 was applied: never edit applied migrations).
insert into sec_permission (id, code, description) values (11, 'ADMIN_MASTERS:MANAGE', 'Maintain branch hierarchy and masters');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r, sec_permission p where r.code = 'ADMIN' and p.code = 'ADMIN_MASTERS:MANAGE';
