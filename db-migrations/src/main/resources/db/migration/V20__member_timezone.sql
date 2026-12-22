-- CON-50: members have a required IANA timezone and timed events carry the
-- creator's timezone so event times can be shown in each member's zone.
-- Dev-only data reset (follows the V9 precedent): existing groups have no member
-- timezone and existing timed events have no event timezone, so clear them before
-- adding the new NOT NULL column. No production data exists yet.

-- Delete events first: events.created_by -> members is ON DELETE RESTRICT and could
-- otherwise block the cascade that runs when groups are deleted.
delete from events;
delete from groups;

alter table members add column time_zone varchar(64) not null;

alter table members
    add constraint ck_members_time_zone_nonblank
    check (length(btrim(time_zone)) > 0);

comment on column members.time_zone is 'Required IANA timezone id (region-style or UTC)';

alter table events add column time_zone varchar(64) null;

alter table events
    add constraint ck_events_time_zone_shape
    check ((all_day and time_zone is null)
        or (not all_day and time_zone is not null));

comment on column events.time_zone is 'Creator IANA timezone for the wall-clock event times; null when all-day';
