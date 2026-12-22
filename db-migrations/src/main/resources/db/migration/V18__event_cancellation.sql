-----------------------------------------------------------------------------
-- Filename:  V18__event_cancellation.sql
-- CON-32: events can be soft-cancelled by any group member.
-----------------------------------------------------------------------------

alter table events drop constraint ck_events_status;

alter table events
    add constraint ck_events_status
    check (status in ('PROPOSED', 'CONFIRMED', 'CANCELLED'));

alter table events add column cancelled_at           timestamptz null;
alter table events add column cancelled_by_member_id integer     null;

alter table events
    add constraint fk_events_cancelled_by_member_id
    foreign key (cancelled_by_member_id) references members(id) on delete set null;

alter table events
    add constraint ck_events_cancelled_shape
    check ((status = 'CANCELLED' and cancelled_at is not null)
        or (status <> 'CANCELLED' and cancelled_at is null));

comment on column events.cancelled_at           is 'When the event was cancelled; set if and only if status is CANCELLED';
comment on column events.cancelled_by_member_id is 'The member who cancelled the event, if known';
