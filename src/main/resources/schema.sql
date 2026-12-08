drop table if exists notification_attempts;

create table notification_attempts (
    id bigint primary key,
    notification_type varchar(32) not null,
    recipient varchar(255) not null,
    payload clob,
    -- N = new, S = sent, E = failed, U = unsupported, R = rejected.
    status varchar(1) not null,
    consecutive_failure_count integer not null,
    dispatch_count integer not null,
    blocked varchar(1) not null,
    status_message varchar(255),
    created_at timestamp not null,
    updated_at timestamp not null
);

create index ix_notification_attempts_recipient on notification_attempts (recipient);
create index ix_notification_attempts_status on notification_attempts (status);
