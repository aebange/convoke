-- CON-24: member availability at three detail levels (whole days, time blocks and a
-- recurring weekly pattern). Each entry has a FREE or BUSY status. One-off entries
-- (DAY and BLOCK) override the weekly pattern for that date; merging the layers is
-- CON-25. Times are local wall-clock times, matching event_dates.proposed_date.
create table member_availability
(
    id              integer     not null    default nextval('seq_table_ids'),
    group_id        integer     not null,
    member_id       integer     not null,
    kind            varchar(10) not null,
    status          varchar(10) not null    default 'FREE',
    on_date         date            null,
    day_of_week     smallint        null,
    start_time      time            null,
    end_time        time            null,
    created_at      timestamp   not null    default now(),

    primary key (id),
    constraint fk_member_availability_group_id
        foreign key (group_id)  references groups(id)  on delete cascade,
    constraint fk_member_availability_member_id
        foreign key (member_id) references members(id) on delete cascade,
    constraint ck_member_availability_kind
        check (kind in ('DAY', 'BLOCK', 'WEEKLY')),
    constraint ck_member_availability_status
        check (status in ('FREE', 'BUSY')),
    constraint ck_member_availability_day_shape
        check (kind <> 'DAY'
            or (on_date is not null
                and day_of_week is null
                and start_time is null
                and end_time is null)),
    constraint ck_member_availability_block_shape
        check (kind <> 'BLOCK'
            or (on_date is not null
                and day_of_week is null
                and start_time is not null
                and end_time is not null
                and end_time > start_time)),
    constraint ck_member_availability_weekly_shape
        check (kind <> 'WEEKLY'
            or (on_date is null
                and day_of_week is not null
                and day_of_week between 1 and 7
                and ((start_time is null and end_time is null)
                    or (start_time is not null
                        and end_time is not null
                        and end_time > start_time))))
);
comment on table member_availability is 'Member availability entries: whole days (DAY), time blocks (BLOCK) and recurring weekly patterns (WEEKLY). Times are local wall-clock with no time zone';

-- One whole-day entry per member per date; BLOCK and WEEKLY overlaps are allowed.
create unique index uq_member_availability_day
    on member_availability (member_id, on_date)
    where kind = 'DAY';

create index ix_member_availability_group_id
    on member_availability (group_id, member_id);
