-- Task 37: role task queue with claim / release / reassign (Blueprint 3, 9.1).
alter table wf_task add column claimed_at timestamptz;
create index ix_wf_task_assignee on wf_task (assigned_user) where status = 'OPEN' and assigned_user is not null;

insert into sec_permission (id, code, description) values
 (151, 'TASK:VIEW_ALL', 'View the task queue of any role (supervisor), inside the data scope'),
 (152, 'TASK:REASSIGN', 'Reassign an open task to another user holding its role');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('ADMIN','TASK:VIEW_ALL'), ('ADMIN','TASK:REASSIGN'),
  ('SANCTIONING_AUTHORITY','TASK:VIEW_ALL'), ('SANCTIONING_AUTHORITY','TASK:REASSIGN'),
  ('COLLECTION_MANAGER','TASK:VIEW_ALL'), ('COLLECTION_MANAGER','TASK:REASSIGN'),
  ('AUDITOR','TASK:VIEW_ALL')
) on conflict do nothing;
