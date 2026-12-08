create table if not exists blocked_recipients
(
    recipient varchar(255) not null,
    channel   varchar(32)  not null,
    primary key (recipient, channel)
);

drop table if exists notification_attempts;

create table notification_attempts
(
    id                     bigint generated always as identity primary key,
    notification_type      varchar(32)  not null,
    recipient              varchar(255) not null,
    payload                clob,
    status                 varchar(32)  not null,
    failure_count_snapshot integer      not null,
    status_message         varchar(255),
    created_at             timestamp    not null,
    updated_at             timestamp    not null
);

create index ix_notification_attempts_recipient_channel_time
    on notification_attempts (recipient, notification_type, created_at);
create index ix_notification_attempts_status on notification_attempts (status);

drop table if exists failure_counter;

create table failure_counter
(
    counter_name              varchar(64) primary key,
    consecutive_failure_count integer not null check (consecutive_failure_count >= 0)
);

insert into failure_counter (counter_name, consecutive_failure_count)
values ('NOTIFICATION_EMAIL', 0),
       ('NOTIFICATION_SMS', 0),
       ('NOTIFICATION_PUSH', 0);
