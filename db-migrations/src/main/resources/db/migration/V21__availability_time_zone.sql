-- CON-51: timed availability entries remember the IANA time zone they were entered in
-- so they can be shown and resolved in each viewer's zone. Whole-day entries (DAY and
-- WEEKLY without times) are floating calendar days and carry no zone.
alter table member_availability add column time_zone varchar(64) null;

update member_availability a
set time_zone = m.time_zone
from members m
where m.id = a.member_id
  and a.start_time is not null;

alter table member_availability
    add constraint ck_member_availability_time_zone_shape
    check ((time_zone is null) = (start_time is null));

alter table member_availability
    add constraint ck_member_availability_time_zone_nonblank
    check (time_zone is null or length(btrim(time_zone)) > 0);

comment on column member_availability.time_zone is 'IANA timezone the wall-clock start_time and end_time were entered in; null for whole-day entries';
comment on table member_availability is 'Member availability entries: whole days (DAY), time blocks (BLOCK) and recurring weekly patterns (WEEKLY). Timed entries store local wall-clock times in start_time/end_time, interpreted in time_zone; whole-day entries are floating calendar days';
