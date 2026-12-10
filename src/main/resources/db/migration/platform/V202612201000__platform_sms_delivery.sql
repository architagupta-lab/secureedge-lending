-- SMS delivery reports (msg24x7 MessageStatus), polled after sending. Recorded on the notification row;
-- journey messages (com_message) are updated through the SmsDeliveryUpdated event.
alter table ntf_notification
    add column delivery_status     varchar(10) check (delivery_status in ('PENDING','DELIVERED','FAILED','UNKNOWN')),
    add column delivery_detail     varchar(60),
    add column delivered_at        timestamptz,
    add column delivery_checked_at timestamptz;

create index ix_ntf_notification_delivery_due on ntf_notification (sent_at)
    where channel = 'SMS' and status = 'SENT' and (delivery_status is null or delivery_status = 'PENDING');
