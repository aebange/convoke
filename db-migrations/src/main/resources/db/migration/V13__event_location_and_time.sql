-- CON-27: optional location and a time of day for events. The time is a local
-- wall-clock time of day with no date and no time zone; the date comes from the
-- candidate dates (CON-29) and the confirmed date (CON-30). An event is either
-- all-day (no times) or has a start time with an optional end time later that day.
alter table events add column location   varchar(200)    null;
alter table events add column all_day    boolean         not null    default true;
alter table events add column start_time time                null;
alter table events add column end_time   time                null;

alter table events
    add constraint ck_events_time_shape
    check ((all_day
                and start_time is null
                and end_time is null)
        or (not all_day
                and start_time is not null
                and (end_time is null or end_time > start_time)));

comment on column events.location   is 'Optional free-text location, at most 200 characters';
comment on column events.all_day    is 'True when the event has no time of day; existing events default to all-day';
comment on column events.start_time is 'Local wall-clock start time, required unless the event is all-day';
comment on column events.end_time   is 'Local wall-clock end time, optional, and must be after the start time';
